# 阶段 1 数据接线：MySQL 8 + Redis

本文件说明「一张白机怎么把 foray-server 接到真实 MySQL 8 与 Redis 上」，
以及本轮**实测到哪里、哪些还没验**。命令都是可复制执行的。

---

## 1. 先看约束：为什么必须真接

骨架期（OA-PLAN-9）为了让单体能在没有 MySQL/Redis 的机器上起来，在 `application-local.yaml`
里用 `spring.autoconfigure.exclude` 摘掉了七个自动配置类（Redisson、yudao Redis、
缓存、Redis MQ、XXL-Job、多租户）。代价是**整条数据链路是死的**：

- 登录接口拿不到 token（安全链依赖 Redis 存 token）；
- 租户拦截器不生效，`system_*` 表的 `tenant_id` 过滤等于没有；
- 考勤周度重算要用的定时任务执行器根本没起来。

本轮按需求把这份黑名单整段删掉，改为**真实配置**。回归测试 `tests/test_datasource_config.py`
把它钉死：任何 `autoconfigure: / exclude:` 段回流都会让测试变红。

---

## 2. 依赖从哪来

| 组件 | 来源 | 为什么不走官方仓库 |
| --- | --- | --- |
| MySQL 8 | `docker-compose.yml` 的 `mysql:8.0` 镜像 | 官方镜像，无需额外说明 |
| Redis 7 | `docker-compose.yml` 的 `redis:7-alpine` 镜像 | 官方镜像 |
| yudao 官方 SQL | `.ref/yudao-jdk17/sql/mysql/ruoyi-vue-pro.sql` | yudao 未发布到 Maven Central，需按 `docs/stage1-skeleton.md` §3 本地 install |

`.ref/` 整棵目录已在 `.gitignore` 里，只在开发机存在，不进版本库。重新获取命令：

```bash
mkdir -p .ref && cd .ref
git clone --depth 1 --branch master-jdk17 https://github.com/YunaiV/yudao-cloud.git yudao-jdk17
cd yudao-jdk17 && git sparse-checkout set --no-cone '/*' '!/yudao-ui'
```

---

## 3. 起数据层

```bash
cp docker/foray.env.example docker/foray.env
$EDITOR docker/foray.env          # 把所有 CHANGE-ME 换成本机口令
docker compose --env-file docker/foray.env up -d
docker compose --env-file docker/foray.env ps   # 两个容器都要是 healthy
```

`docker/foray.env` 已被 `.gitignore` 忽略；仓库里只有 `docker/foray.env.example` 模板，
模板里除占位串外没有任何值，回归测试会校验这一点。

**打不开 Docker 守护进程时**（本机当前就是这个状态：`/var/run/docker.sock` 属 `root:docker`，
当前用户不在 `docker` 组，且 `sudo` 需要密码）：

```bash
sudo usermod -aG docker "$USER"   # 之后重新登录，或在本终端执行 newgrp docker
# 或者本次临时用 sudo：
sudo docker compose --env-file docker/foray.env up -d
```

`scripts/init-db.sh` 检测到这种情况会直接打印上面这两条命令并以非零码退出。

---

## 4. 初始化库表

```bash
scripts/init-db.sh                       # 读 docker/foray.env
scripts/init-db.sh --force-db            # 删库重建（本地专用，会丢数据）
```

脚本做四件事：等 MySQL healthy → 建库 `foray_oa`（utf8mb4 / utf8mb4_bin）→ 导入官方
`ruoyi-vue-pro.sql` → 校验 `system_users / system_dept / system_role / infra_file /
infra_config` 五张表存在且 `admin` 唯一，最后给应用账号补一次授权。

幂等：库里已有 `system_users` 且 `admin` 存在，直接跳过并提示加 `--force-db` 重建。

---

## 5. 起单体

```bash
export JAVA_HOME=$PWD/.ref/toolchain/jdk-21.0.13.1+2
export PATH=$JAVA_HOME/bin:$PWD/.ref/toolchain/apache-maven-3.9.9/bin:$PATH
set -a; source docker/foray.env; set +a          # 让 ${FORAY_*} 占位取到值
mvn -B -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

登录（初始账号 `admin`，口令 `admin123`；`infra_config` 的 `system.user.init-password=123456`
是**新建用户**的初始口令，不是 admin 的）：

```bash
curl -s -X POST 'http://127.0.0.1:48080/admin-api/system/auth/login' \
  -H 'Content-Type: application/json' \
  -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"admin123"}'
# → {"code":0,"data":{"accessToken":"..."}}
```

带 token 取业务数据：

```bash
curl -s 'http://127.0.0.1:48080/admin-api/system/user/page?pageNo=1&pageSize=10' \
  -H "Authorization: Bearer $TOKEN" -H 'tenant-id: 1'
# → {"code":0,"data":{"list":[{"id":1,"username":"admin",...}],"total":...}}
```

> `tenant-id` 头：`yudao.tenant.enable` 本轮默认 `false`（阶段 0 对照表里 foray_* 业务表不带
> `tenant_id`），但官方 `system_*` 表本身有租户列，带上 `tenant-id: 1` 与官方 SQL 的初始租户一致。
> 若要打开多租户拦截，把 `FORAY_TENANT_ENABLE=true` 即可，不需要改代码。

---

## 6. 环境变量清单

全部变量在 `docker/foray.env.example` 里有注释说明，此处只列分组：

| 分组 | 变量 | 默认/说明 |
| --- | --- | --- |
| MySQL | `FORAY_DB_HOST` / `PORT` / `NAME` / `USERNAME` / `PASSWORD` | `127.0.0.1` / `3306` / `foray_oa` / `foray` / 空 |
| MySQL 容器 | `FORAY_DB_ROOT_PASSWORD` | 必填，供 `init-db.sh` 导入 SQL |
| Redis | `FORAY_REDIS_HOST` / `PORT` / `DATABASE` / `PASSWORD` | `127.0.0.1` / `6379` / `0` / 空 |
| Druid 监控台 | `FORAY_DRUID_USER` / `PASSWORD` | `/druid/*` 控制台凭据 |
| 多租户 | `FORAY_TENANT_ENABLE` | `false`（stage0 对照表不带 tenant_id） |
| mock 登录 | `FORAY_SECURITY_MOCK_ENABLE` / `SECRET` | `true` / `foray-local-mock`（生产必须换） |
| MyBatis 加解密 | `FORAY_MYBATIS_ENCRYPTOR_PASSWORD` | 空；生产必须注入 |
| XXL-Job | `FORAY_XXL_JOB_ENABLED` / `ADMIN_ADDRESSES` / `ACCESS_TOKEN` | `true` / 空（不接调度中心也能起） / 占位 |
| 微信客户端 | `FORAY_WX_MP_*` / `FORAY_WX_MINIAPP_*` | 全空（阶段 1 不接微信） |

---

## 7. 实测回执（本轮）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 后端编译打包 | `mvn -B -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package` | BUILD SUCCESS，5 模块 |
| 用户态 MySQL 8 起实例 | `mysqld --no-defaults --initialize-insecure ...` + `mysqld --no-defaults ... --port=3306` | 8.0.40 起来，3306 listen |
| 官方库表初始化 | `mysql ... < .ref/yudao-jdk17/sql/mysql/ruoyi-vue-pro.sql` | 61 s 导入完成，48 张表，`admin` id=1 tenant_id=1 |
| 用户态 Redis | `.ref/toolchain/redis-server --requirepass ...` | `AUTH`/`PING` → `+OK`/`+PONG` |
| 黑名单清除后的单体启动 | `java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local` | `Started ForayServerApplication`（21.4 s），Tomcat 48080，Redis/MySQL 均连真实实例 |
| 登录取 token | `POST /admin-api/system/auth/login` | `{"code":0,"data":{"userId":1,"accessToken":"..."}}` |
| 带 token 取业务数据 | `GET /admin-api/system/user/page?pageNo=1&pageSize=3` | `code=0`，`total=27`，返回真实用户行 |
| 部门树 | `GET /admin-api/system/dept/list` | `code=0`，返回「芋道源码」「领…」等真实部门 |
| 配置约束回归 | `python3 -m pytest tests -q` | 见文末 |

以下四条是「单体化」过程中必须记住的坑，均为实测得出，已写进代码与配置：

1. **模块 jar 不能是官方 repackage 产物。** `.ref/m2` 里直接 `mvn install` 出来的
   `yudao-module-system-server` 业务类在 `BOOT-INF/classes/` 下，classpath 扫描读不到，
   症状是启动只注册 10 个映射、日志一句 `No MyBatis mapper was found in '[cn.iocoder.yudao]' package`。
   重新装模块时必须带 `-Dspring-boot.repackage.skip=true`：
   ```bash
   cd .ref/yudao-jdk17
   rm -rf yudao-module-system/yudao-module-system-server/target \
          yudao-module-infra/yudao-module-infra-server/target
   mvn -B -o -Dmaven.repo.local=<repo>/.ref/m2 -DskipTests -Dspring-boot.repackage.skip=true \
       -pl yudao-module-system/yudao-module-system-server,yudao-module-infra/yudao-module-infra-server install
   ```
   `-o` 必须加：不加会去 central 拉 maven-clean-plugin 并握手失败；也不要走 `clean`，直接删 `target`。
   `unzip -l <jar> | grep -c BOOT-INF` 应为 0。
2. **改完 yaml 必须重新 `package`。** 配置在 jar 里的 `BOOT-INF/classes/application.yaml`，
   只改源文件不重打包，跑起来还是旧配置（本轮因此误判过两次，也才会看到 `sms-code` 反复报空）。
3. **`@PermitAll` 扫描不到要靠 `permit-all-urls` 兜底。** yudao 的
   `YudaoWebSecurityConfigurerAdapter` 在 `RequestMappingHandlerMapping` 完成前扫 `@PermitAll`，
   单体里会扫到空集合，于是连 `login` 都要求认证。`application.yaml` 的 `yudao.security.permit-all-urls`
   显式列出登录/登出/验证码三个地址，并注释说明原因。
4. **模块间 Feign 必须自指回单体。** yudao 的 system/infra 之间通过服务名
   `system-server` / `infra-server` 互调（校验 token、查角色、写访问与错误日志），官方靠 Nacos
   解析实例；本工程不引注册中心，所以：
   - `application.yaml` 配 `spring.cloud.openfeign.client.config.{system-server,infra-server}.url`
     指回 `http://127.0.0.1:${server.port}`；
   - RPC 路径前缀 `/rpc-api/{system|infra}` 与 `/admin-api`、`/app-api` 不同，需要补一档映射。
     这一步**不要**自己声明第二个 `WebMvcRegistrations`——它会顶掉 yudao 自己那个，
     连带丢掉 admin/app 前缀，症状是 `AreaController` 与 `AppAreaController` 撞到同一路径，
     启动报 `Ambiguous mapping`；正确做法是在 yudao 配好的 `RequestMappingHandlerMapping`
     上追加前缀，见
     `foray-server/src/main/java/cn/foray/oa/server/rpc/RpcPathPrefixPostProcessor.java`。

其它与需求「边界与异常处理」相关的实测事实：

- 初始管理员口令是 **`admin123`**，不是 `infra_config` 里 `system.user.init-password` 的 `123456`
  （后者是新建用户的初始密码）。
- `wx.mp` / `wx.miniapp` 的 `config-storage.type` 必须是 `Memory`：填 `Redisson` 时空 `appId`
  会在 `WxMaRedissonConfigImpl.setAppid` 抛 NPE。
- `yudao.sms-code` 与 `yudao.codegen` 两组属性都是 `@NotEmpty`/`@NotNull`，不接对应功能也必须占位，
  否则启动直接失败。
- `/admin-api/system/user/list` 是「按 ids 批量查」的接口，缺 `ids` 返回 400；分页走 `/page`。

---

## 8. Docker 路径与未联调项

本轮**用用户态二进制**（`.ref/toolchain/mysql`、`.ref/toolchain/redis-server`）完成了真库联调，
`docker compose` 那一路**未实测**，原因是 `/var/run/docker.sock` 属 `root:docker`、
当前用户 `ryanz` 不在 `docker` 组、`sudo -n` 需要密码。`docker-compose.yml` 与
`scripts/init-db.sh` 已按同一份变量模板写好，装上 docker 后按下面顺序重跑即可：

```bash
sudo usermod -aG docker "$USER" && newgrp docker      # 或本次用 sudo
docker compose --env-file docker/foray.env up -d
scripts/init-db.sh
set -a; source docker/foray.env; set +a
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local &
curl -s -X POST 'http://127.0.0.1:48080/admin-api/system/auth/login' \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"admin123"}'
```

用户态实例（本轮实测走通的那条路）启动方式：

```bash
# MySQL 8（.ref/toolchain/mysql/bin/mysqld）
LD_LIBRARY_PATH=$PWD/.ref/toolchain/lib/usr/lib/x86_64-linux-gnu \
  .ref/toolchain/mysql/bin/mysqld --no-defaults \
  --basedir=$PWD/.ref/toolchain/mysql --datadir=$PWD/.ref/mysql-data \
  --port=3306 --socket=/tmp/foray-mysql.sock --pid-file=/tmp/foray-mysql.pid \
  --log-error=/tmp/foray-mysql.err --bind-address=127.0.0.1 \
  --default-time-zone=+08:00 --character-set-server=utf8mb4 --collation-server=utf8mb4_bin &

# Redis 7.4.2（.ref/toolchain/redis-server）
.ref/toolchain/redis-server --port 6379 --requirepass "$FORAY_REDIS_PASSWORD" --daemonize yes
```

---

## 9. 与 plan.md 的对应

| plan.md 条目 | 本轮落实 |
| --- | --- |
| 3.1 不引注册中心/配置中心 | `foray-server/pom.xml` 对两个 yudao 模块各排除 nacos discovery/config（回归测试校验数量 ≥2） |
| 3.2 模块化单体 | 数据层只有一组 datasource master + 一个 Redis，所有 foray 模块共享 |
| 阶段 1「底座」出口：能登录、能按组看到不同菜单 | 数据前提本轮打通；组/角色/菜单口径与飞书 SSO 见 `docs/stage1-auth-and-theme.md` |
| 阶段 3「考勤周度重算（定时任务）」 | XXL-Job 执行器按官方口径配置（`xxl.job.enabled` + admin 地址位），调度中心阶段 3 落地 |