# 阶段 6：部署到局域网测试服务器

目标：把 Foray OA 装到局域网里的一台机器上，战队成员用浏览器就能打开试运行。
出口条件（`plan.md` 阶段表第 6 行）：局域网内可访问、账号可登录、核心页面可打开。

本次目标机：**RyanNAS**（fnOS，Debian 12，x86_64，8GB 内存），wlan 网段 `192.168.15.201`。

## 1. 拓扑

```
成员浏览器
   │  http://192.168.15.201:18080/
   ▼
[nginx 容器 :80]  ── 静态 ── web/dist
   │   /admin-api/* 反代
   ▼
[foray-server 容器 :48080]  java -jar，TZ=Asia/Shanghai
   │
   ├── [mysql 容器 :3306]   不对外
   └── [redis 容器 :6379]   不对外
```

四个容器一个 compose 网络 `foray`，只有 nginx 映射到宿主。

**为什么是 18080**：那台机器 80/443 已被 fnOS 系统 nginx 占用（面板在 5666）。测试环境不做反向代理，直接用高端口，避免动系统配置——fnOS 更新会覆盖 `/etc/nginx` 下的自定义 server 块。

**为什么不用宿主直接跑 java**：依赖（JDK 21、MySQL 8、Redis 7）在 NAS 上都没有，装系统级依赖要 sudo 且会污染 fnOS；容器化后升级只要换 jar 重启。

## 2. 前置条件

| 项 | 要求 | 本次实测 |
| --- | --- | --- |
| 架构 | x86_64 或 arm64（jar 跨架构，镜像分架构） | x86_64 ✓ |
| Docker | 20+，当前用户在 `docker` 组 | 28.5.2，用户组含 docker ✓ |
| Compose | v2（`docker compose` 子命令） | v2.40.3 ✓ |
| 磁盘 | 数据卷所在分区 ≥ 5GB 可用 | `/vol1` 剩 138GB ✓（根分区只剩 1.9GB，**别放根**） |
| 内存 | ≥ 4GB 可用 | 7.7GB 总，可用 5.4GB ✓ |
| 端口 | 18080 空闲 | 空闲 ✓ |

## 3. 部署包

在仓库根目录组装（`app/` 是唯一的大文件，约 190MB）：

```bash
bash /tmp/build-foray.sh                    # 产出 foray-server/target/*.jar
cd web && npx vite build && cd ..           # 产出 web/dist

mkdir -p /tmp/pkg/{app,web,web/dist,sql,compose,env}
cp foray-server/target/foray-server-0.1.0-SNAPSHOT.jar /tmp/pkg/app/foray-server.jar
cp -r web/dist/. /tmp/pkg/web/dist/
cp sql/*.sql /tmp/pkg/sql/
cp .ref/yudao-jdk17/sql/mysql/ruoyi-vue-pro.sql /tmp/pkg/sql/00-yudao-schema.sql
cp deploy/docker-compose.deploy.yml /tmp/pkg/compose/docker-compose.yml
cp deploy/nginx.container.conf /tmp/pkg/compose/nginx.conf
cp deploy/foray.deploy.env.example /tmp/pkg/env/foray.env    # 再改掉 CHANGE-ME
cp deploy/init-deploy-db.sh /tmp/pkg/

rsync -az /tmp/pkg/ RyanZ@192.168.15.201:/vol1/1000/foray-oa/
```

服务器上的目录：

```
/vol1/1000/foray-oa/
├── app/foray-server.jar        后端 jar
├── web/dist/                   前端构建产物
├── sql/                        00-yudao-schema.sql + 11 份 foray-*.sql
├── compose/                    docker-compose.yml + nginx.conf
├── env/foray.env               本机口令（不进仓库）
├── data/mysql, data/redis     数据卷
├── logs/                       后端日志挂载点
└── init-deploy-db.sh
```

### 3.1 升级时只传 jar 的坑

`docker-compose.deploy.yml` 里 server 挂的是**固定名** `app/foray-server.jar`，
而 `target/` 下的产物带版本号。直接 `rsync .../foray-server-0.1.0-SNAPSHOT.jar host:.../app/`
会在服务器上留下**第二个文件**，容器仍然跑旧的那个——实测踩过：连续三次「上传 + 重启」都以为
生效了，实际跑的一直是 00:12 的旧 jar，表现为「代码改了、行为没变」。

正确做法（二选一）：

```bash
# A. 直接传成固定名
rsync -az foray-server/target/foray-server-0.1.0-SNAPSHOT.jar RyanZ@HOST:/vol1/1000/foray-oa/app/foray-server.jar

# B. 传完改名
rsync -az foray-server/target/foray-server-0.1.0-SNAPSHOT.jar RyanZ@HOST:/vol1/1000/foray-oa/app/
ssh RyanZ@HOST 'cd /vol1/1000/foray-oa && cp -f app/foray-server-0.1.0-SNAPSHOT.jar app/foray-server.jar'
```

判据：`docker exec foray-server ls -l --time-style=+%H:%M /app/foray-server.jar` 的时间要对得上本次构建。

## 4. 起服务

```bash
cd /vol1/1000/foray-oa
docker compose --env-file env/foray.env -f compose/docker-compose.yml pull     # 首次约 1GB
docker compose --env-file env/foray.env -f compose/docker-compose.yml up -d mysql redis
./init-deploy-db.sh                                                            # 等就绪 + 导 SQL
docker compose --env-file env/foray.env -f compose/docker-compose.yml up -d
```

`init-deploy-db.sh` 会做：等 MySQL 健康 → 幂等检查（已有 `system_users.admin` 就跳过）→ 导 48 张官方表 → 依次导 11 份 foray schema → 打印表数量。

## 5. 首次起来之后

`foray-server` 启动时会自动做两件事：Flowable 建 `ACT_*` 表、部署两条 BPMN（事项验收 / 采购批复）。

但**业务部门、角色、菜单、功能权限不自动建**，要显式跑一次 seed：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:18080/admin-api/system/auth/login \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"admin123"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["data"]["accessToken"])')

curl -s -X POST http://127.0.0.1:18080/admin-api/foray/group/seed -H "Authorization: Bearer $TOKEN"
```

seed 建出 5 个部门（机械/硬件/电控/算法/运营，挂在「Foray 战队」下）、5 个角色（foray_admin/leader/maintainer/member/guest）、6 个一级菜单与各自的按钮权限。

成员账号要么在管理中心里建，要么走接口（下面以机械组组长为例，`deptId` 用 seed 后的实际值）：

```bash
# 建账号
curl -s -X POST http://127.0.0.1:18080/admin-api/system/user/create \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"mec001","nickname":"机械小王","password":"换成强口令","deptId":155,"mobile":"13800000285"}'
# 授角色（roleId 用 /system/role/list 里的 foray_leader 对应值）
curl -s -X PUT "http://127.0.0.1:18080/admin-api/system/permission/assign-role?userId=<uid>" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"roleIds":[<roleId>]}'
```

**租户要记得是 1**：所有请求都带 `tenant-id: 1`。这是本工程与 yudao 演示数据的差别，漏了会在 BPM 待办上表现为「查不到任何待办」。

## 6. 验证清单

```bash
# 1 容器都活着
docker compose --env-file env/foray.env -f compose/docker-compose.yml ps

# 2 后端健康
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:18080/admin-api/actuator/info

# 3 前端可打开
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:18080/

# 4 两条 BPMN 已部署（应有两行，TENANT_ID_=1）
docker exec foray-mysql mysql -uroot -p"$FORAY_DB_ROOT_PASSWORD" foray_oa \
  -e "SELECT KEY_, NAME_, TENANT_ID_ FROM ACT_RE_PROCDEF GROUP BY KEY_, NAME_, TENANT_ID_;"

# 5 从别的机器访问（不是 NAS 自己）
curl -s -o /dev/null -w '%{http_code}\n' http://192.168.15.201:18080/
```

浏览器侧还要人工确认三件事：登录页打得开、`admin` 能进工作台、事项/采购页能列出数据（空库时是空状态，不是报错）。

### 6.1 真机实测耗时（RyanNAS，2026-12-02）

| 步骤 | 耗时 | 说明 |
| --- | --- | --- |
| 上传 194MB 部署包 | 19.7 s | rsync 局域网约 10 MB/s |
| 首次拉四个镜像 | 约 6 min | 走 daemon 代理，`mysql:8.0`（799MB）最慢 |
| **MySQL 首启初始化** | **4 min 31 s** | 慢盘上建系统库与 root；脚本原来只等 120s，改 300s 才稳 |
| 导入 85 张表 | 约 1 min | yudao 48 + foray 31 + bpm |
| **首次启动 server** | **10 min 50 s** | Flowable 在慢盘上建 ACT_ 表，日志停在 `alter table ACT_RU_EXTERNAL_JOB` |
| **二次启动 server** | **43~50 s** | Flowable 表已存在，不再建表 |

结论：**首次部署按 20 分钟规划**，之后每次重启 1 分钟内。慢盘上别把 Flowable 建表误判成死锁——
`docker stats` 里 CPU 很低、`processlist` 里能看到 `copy to tmp table` 就是在干活。

## 7. 故障处置

| 症状 | 原因 | 处理 |
| --- | --- | --- |
| 容器起来了但 `curl` 一直 000 / 超时 | 后来覆盖了 jar 但没重启，JVM 里 `NoClassDefFoundError` 让 HTTP 线程全废 | `docker compose ... restart server`；**每次换 jar 必须重启** |
| `Unknown column 'tenant_id'` | 某张表没在 `yudao.tenant.ignore-tables` 里，且建表时漏了 `tenant_id` 列 | 看日志定位表名，补进 `application.yaml` 的 ignore-tables 后重建镜像 |
| 登录报「没有该操作权限」403 | 角色还没 seed，或 seed 后没清 Redis 权限缓存 | 重跑 seed，`docker exec foray-redis redis-cli -a <pw> --scan --pattern '*permission*' \| xargs ... del` |
| BPM 待办查不到 | 请求没带 `tenant-id: 1`，或用户没绑 `system_user_role` | 补齐租户头与角色绑定 |
| 镜像拉不动 | 走了 mihomo 代理但代理容器没起 | `docker start mihomo` 后重试；daemon 里 proxies 指向 `127.0.0.1:7890` |
| 页面空白 | nginx 没挂到 `web/dist` | `docker exec foray-nginx ls /usr/share/nginx/html` 应为 `index.html assets/` |
| 改了代码但行为没变 | 传给容器的 jar 不是新构建的：`docker exec foray-server ls -l --time-style=+%H:%M /app/foray-server.jar` 与本地 `target/*.jar` 对时间，见 §3.1 |
| 每次重启多一个流程定义版本 | 旧版本用「读部署产物逐行比较」做幂等，而 Flowable 会把资源名规范化成 `xxx.bpmn`，恒判不一致。现已改为「模型描述里的 BPMN sha256 指纹」，重启后 `SELECT KEY_, COUNT(*) FROM ACT_RE_PROCDEF GROUP BY KEY_` 应保持不变 |
| 首次启动两条 BPMN 部署失败（`Unparseable number: "${forayRoleId:foray_leader}"`） | 空库角色还没 seed，占位符换不掉。现已在角色缺失时整批跳过，跑完 seed 会自动补部署，**不用再手动重启** |


## 8. 升级与回滚

升级：替换 `app/foray-server.jar`（后端）或 `web/dist/`（前端）→ `docker compose ... restart server` / `nginx -s reload`（容器内 `nginx -s reload` 或直接 restart）。

回滚：镜像用固定 tag（`mysql:8.0`/`redis:7-alpine`/`nginx:1.27-alpine`/`eclipse-temurin:21-jre`），后端回滚就是把旧 jar 拷回来重启；数据结构变更靠 `sql/` 里的 `CREATE TABLE IF NOT EXISTS`，**没有自动降级**，涉及删列的变更要先备份 `data/mysql`。

备份：

```bash
docker exec foray-mysql mysqldump -uroot -p"$FORAY_DB_ROOT_PASSWORD" \
  --single-transaction --routines foray_oa | gzip > /vol1/1000/foray-oa/backup-$(date +%F).sql.gz
```

## 9. 已知边界

- 飞书 SSO 未接：`FORAY_FEISHU_ENABLE=false`，成员用账号密码登录；接真实企业自建应用后填 `APP_ID/APP_SECRET/REDIRECT_URI` 即可。
- 只有 http，没有 https。局域网内网可接受；要 https 就把 `:18080` 换成 fnOS 面板的反向代理条目（会随系统更新被覆盖，需留意）。
- 没有做多实例/负载均衡：单体 + 单库，重启有 25 秒不可用窗口。
- 旧门户 `foray-portal`（8000 端口）仍在这台机器上跑，两套并行符合 `plan.md` §7 第 1 条「旧门户保留只读窗口」。