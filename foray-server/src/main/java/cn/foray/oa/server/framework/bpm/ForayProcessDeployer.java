package cn.foray.oa.server.framework.bpm;

import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelMetaInfoVO;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelFormTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelTypeEnum;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmProcessDefinitionInfoDO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.Model;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动时把 {@code resources/bpmn} 下的两条流程幂等部署进 Flowable。
 *
 * <p>为什么必须自动部署而不是让管理员在流程设计器里点一遍：
 * <ol>
 *   <li>新建库时 {@code bpm_*} 表是空的（官方 SQL 没有 bpm 的 seed 数据），
 *       没人点一下的话，「提交验收」直接报「流程定义不存在」，而这条错误只有真跑才会暴露；</li>
 *   <li>测试环境与生产环境要能靠同一份代码复现同一条流程；</li>
 *   <li>流程定义要跟着版本走 —— BPMN 改了一次就得重新部署一次。</li>
 * </ol>
 *
 * <p>幂等的判据是「模型已存在且已有 deploymentId」：
 * 已部署过就整体跳过，不做「有变更就升级版本」。原因很实际 ——
 * 每个新版本都会把旧版本挂起，正在跑的老实例会被锁死；
 * 要升级流程请显式删模型再重启，让操作者意识到这是个有副作用的动作。
 */
@Slf4j
@Component
public class ForayProcessDeployer implements ApplicationRunner {

    /**
     * 流程标识 → (资源路径, 流程名称)。顺序即部署顺序，便于日志对照。
     */
    private static final Map<String, DeploySpec> SPECS = new LinkedHashMap<>();

    static {
        // 标题模板里的变量名必须与发起流程时放进 variables 的键一致
        // （见 ForayProcessKeys.VAR_TASK_NAME / VAR_PROCUREMENT_NAME），否则渲染成空串。
        SPECS.put(ForayProcessKeys.TASK_ACCEPT,
                new DeploySpec("bpmn/foray_task_accept.bpmn20.xml", "Foray 事项验收",
                        "/tasks", "/tasks",
                        "事项验收：{" + ForayProcessKeys.VAR_TASK_NAME + "}"));
        SPECS.put(ForayProcessKeys.PROCUREMENT_APPROVE,
                new DeploySpec("bpmn/foray_procure_approve.bpmn20.xml", "Foray 采购批复",
                        "/procurement", "/procurement",
                        "采购批复：{" + ForayProcessKeys.VAR_PROCUREMENT_NAME + "}"));
    }

    @Resource
    private BpmModelService modelService;

    @Resource
    private BpmProcessDefinitionService processDefinitionService;

    @Resource
    private RepositoryService repositoryService;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        // 启动期没有登录上下文，TenantContextHolder 是空的，Flowable 会把流程定义写成
        // ProcessEngineConfiguration.NO_TENANT_ID；可运行期的 BpmProcessInstanceService 是按
        // 当前租户查定义的，结果就是「已部署成功但发起时报流程定义不存在」。
        // 这里显式以 FORAY_TENANT_ID 的身份部署，与 ForayTenantContextFilter 对齐。
        TenantContextHolder.setTenantId(FORAY_TENANT_ID);
        try {
            doDeploy();
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 供 seed 之后补部署：逻辑与启动期一致，区别只在租户上下文要还原给调用方。
     *
     * <p>为什么要单独一个入口：空库首次部署时角色还不存在，启动期只能整批跳过；
     * 把「补部署」挂在 {@code ForayGroupMappingServiceImpl#seed} 末尾，运维就不必再记住
     * 「seed 完还要手动重启一次」——阶段 6 在真机上第一次部署就是踩这个坑。
     */
    public void deployNow() {
        Long previous = TenantContextHolder.getTenantId();
        TenantContextHolder.setTenantId(FORAY_TENANT_ID);
        try {
            doDeploy();
        } finally {
            if (previous != null) {
                TenantContextHolder.setTenantId(previous);
            } else {
                TenantContextHolder.clear();
            }
        }
    }

    /**
     * 逐条幂等部署。
     */
    private void doDeploy() {
        // 角色没就绪时整批跳过：BPMN 的 candidateParam 写的是 ${forayRoleId:foray_leader}，
        // 占位符换不掉就会被 Flowable 当数字解析（NumberFormatException: Unparseable number），
        // 而且失败会在 ACT_RE_MODEL 留下一行 deployment_id 为空的半成品，下次启动还得先清理。
        // 空库首次部署必然走到这里，所以只记 warn 返回，由 seed() 收尾时调 deployNow() 补上。
        if (findRoleIdByCode(LEADER_ROLE_CODE) == null) {
            log.warn("[doDeploy][角色({}) 尚未创建，本轮跳过流程部署；跑完 POST /admin-api/foray/group/seed 会自动补部署]",
                    LEADER_ROLE_CODE);
            return;
        }
        for (Map.Entry<String, DeploySpec> entry : SPECS.entrySet()) {
            String key = entry.getKey();
            DeploySpec spec = entry.getValue();
            try {
                deployIfAbsent(key, spec);
            } catch (Exception ex) {
                // 部署失败不能拦住整个单体启动：事项与采购的普通 CRUD 仍然可用，
                // 只是验收/批复端点会明确报「流程定义不存在」。把原因写进日志，别静默吞。
                log.error("[run][流程({}) 部署失败，验收/批复端点将不可用：{}]", key, ex.getMessage(), ex);
            }
        }
    }

    private void deployIfAbsent(String key, DeploySpec spec) throws IOException {
        Model existing = findModel(key);
        String bpmnXml = resolveRoleParams(readResource(spec.resource()));
        // 幂等判据三条：
        // 1. 部署过；
        // 2. 元信息里有我们要的标题模板（只看 deploymentId 会让新增的 titleTemplate 永远补不上——
        //    加标题模板之前部署过的模型每次启动都被判「已部署，跳过」，重启后待办标题还是老的）；
        // 3. 元信息里的 BPMN 指纹与当前资源一致（只看前两条会让改了 BPMN 永远不生效——
        //    实测踩到：网关变量从 approved 改成 forayPassed，线上还在跑读 approved 的老版本，
        //    组长一点通过就抛 Unknown property 报 500）。
        if (existing != null && existing.getDeploymentId() != null
                && metadataMatches(existing, spec, bpmnXml)) {
            log.info("[deployIfAbsent][流程({}) 已部署且内容未变，跳过（deploymentId={}）]", key, existing.getDeploymentId());
            return;
        }
        BpmModelSaveReqVO reqVO = buildModelReqVO(key, spec, bpmnXml);
        String modelId;
        if (existing == null) {
            modelId = modelService.createModel(reqVO);
        } else {
            // 模型在但没部署成功过（上次启动失败）：先把 meta 补齐再部署。
            // 只调 updateModelBpmnXml 是不够的 —— 它只写 XML 编辑器源，META_INFO_ 里的
            // formType/visible/managerUserIds/formCustom*Path 仍是上次失败时的空值，
            // deployModel 的 validateFormConfig 会继续报「流程表单未配置」。
            modelId = existing.getId();
            reqVO.setId(modelId);
            modelService.updateModel(DEPLOY_OPERATOR_USER_ID, reqVO);
        }
        // deployModel 的 userId 只用于「模型管理员」校验；这里传 1 号（超管），
        // 因为启动期没有登录上下文。不要传 null —— validateModelManager 会当成无权限。
        modelService.deployModel(DEPLOY_OPERATOR_USER_ID, modelId);
        log.info("[deployIfAbsent][流程({}) 部署完成（modelId={}）]", key, modelId);
    }

    /**
     * 把 BPMN 里的角色占位符换成真实角色编号。
     *
     * <p>为什么必须有这一步：yudao 的 {@code BpmTaskCandidateRoleStrategy} 要求
     * {@code candidateParam} 是**角色编号**（{@code StrUtils.splitToLongSet}），
     * 直接写角色 code 会在部署时报 {@code Unparseable number: "foray_leader"}。
     * 而角色编号是 {@code ForayGroupMappingServiceImpl#seed} 运行时生成的，
     * 不能钉死在资源文件里，所以 BPMN 用占位符 {@code ${forayRoleId:foray_leader}}，
     * 部署时按 code 查库替换。
     *
     * <p>角色还没 seed 出来时（新库首次启动），保持占位符不动并打日志 ——
     * 部署会因此失败，但这是**可恢复**的：跑一次
     * {@code POST /admin-api/foray/group/seed} 再重启即可。
     * 不在这里自动 seed：seed 会建部门岗位角色，属于管理员显式动作。
     *
     * @param bpmnXml 原始流程 XML
     * @return 替换后的流程 XML
     */
    private String resolveRoleParams(String bpmnXml) {
        String resolved = bpmnXml;
        for (String roleCode : ROLE_CODE_PLACEHOLDERS) {
            String placeholder = "${forayRoleId:" + roleCode + "}";
            if (!resolved.contains(placeholder)) {
                continue;
            }
            Long roleId = findRoleIdByCode(roleCode);
            if (roleId == null) {
                log.warn("[resolveRoleParams][角色({}) 尚未创建，流程里的候选参数保持占位符；"
                        + "先调 POST /admin-api/foray/group/seed 再重启即可]", roleCode);
                continue;
            }
            resolved = resolved.replace(placeholder, String.valueOf(roleId));
        }
        return resolved;
    }

    /**
     * 按角色编码查编号。
     *
     * <p>直接走 JdbcTemplate：yudao 的 roleService 带租户与缓存条件，
     * 启动期没有登录上下文时不可靠（阶段 2 修部门解析时踩过同一个坑）。
     *
     * @param roleCode 角色编码
     * @return 角色编号；不存在返回 {@code null}
     */
    private Long findRoleIdByCode(String roleCode) {
        // 必须带 tenant_id：同一个角色编码在不同租户下各有自己的行（实测开租户后
        // system_role 里 foray_leader 同时存在 tenant_id=0 与 tenant_id=1 两条）。
        // 不带条件会取到 id 更小的旧租户那条，而部署发生在本工程自己的租户下，
        // 审批环节按候选角色反查用户时就是对不上 → 报「角色不存在」。
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM system_role WHERE code = ? AND tenant_id = ? AND deleted = 0",
                Long.class, roleCode, FORAY_TENANT_ID);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * 两条流程都用它做候选角色；它没建出来之前，部署必然失败。
     */
    private static final String LEADER_ROLE_CODE = "foray_leader";

    /**
     * BPMN 里会用到角色编号的占位符编码。
     */
    private static final List<String> ROLE_CODE_PLACEHOLDERS = List.of(LEADER_ROLE_CODE);

    /**
     * 构造流程模型的保存参数。
     *
     * <p>以下四项是 {@code BpmModelMetaInfoVO} 的 {@code @NotNull}/{@code @NotEmpty} 硬校验，
     * 漏一个 createModel 就抛「流程类型不能为空」这类错，部署随之静默失败。逐一说明取值理由：
     * <ul>
     *   <li>{@code type=10}：BPMN 设计器 —— 流程是手写 {@code .bpmn20.xml}，不是 SIMPLE(20) 简化设计器；</li>
     *   <li>{@code formType=20}：业务表单 —— 事项/采购的业务数据存在各自的 foray_* 表里，
     *       不走 yudao 的 BpmFormDO（formType=NORMAL 才需要 formId）；</li>
     *   <li>{@code visible=true}：模型对管理员可见，便于在设计器里核对流程；</li>
     *   <li>{@code managerUserIds=[1]}：启动期没有登录上下文，固定挂 yudao 内置超管作模型管理员，
     *       deployModel 用同一批人做「模型管理员」校验，两边必须一致。</li>
     * </ul>
     * <p>另外 CUSTOM(业务表单) 还要求给出「发起/查看」两个前端路由，否则 deployModel 报
     * 「流程表单未配置」—— 校验就在 {@code BpmModelServiceImpl#validateFormConfig} 里。
     *
     * @param key      流程标识
     * @param spec     部署信息
     * @param bpmnXml  流程定义 XML
     * @return 保存参数
     */
    private BpmModelSaveReqVO buildModelReqVO(String key, DeploySpec spec, String bpmnXml) {
        BpmModelSaveReqVO reqVO = new BpmModelSaveReqVO();
        reqVO.setKey(key);
        reqVO.setName(spec.name());
        reqVO.setDescription("由 ForayProcessDeployer 在启动时从 classpath 部署：" + spec.resource()
                + "（" + deployFingerprint(bpmnXml) + "）");
        reqVO.setBpmnXml(bpmnXml);
        reqVO.setType(BpmModelTypeEnum.BPMN.getType());
        reqVO.setFormType(BpmModelFormTypeEnum.CUSTOM.getType());
        reqVO.setFormCustomCreatePath(spec.createPath());
        reqVO.setFormCustomViewPath(spec.viewPath());
        reqVO.setVisible(true);
        reqVO.setManagerUserIds(List.of(DEPLOY_OPERATOR_USER_ID));
        // 自定义标题：待办/已办列表里显示「事项验收：底盘加固」而不是只有流程名
        if (spec.titleTemplate() != null) {
            BpmModelMetaInfoVO.TitleSetting titleSetting = new BpmModelMetaInfoVO.TitleSetting();
            titleSetting.setEnable(true);
            // title 是 String（不是 List），模板里的 {变量} 由 yudao 用流程变量渲染
            titleSetting.setTitle(spec.titleTemplate());
            reqVO.setTitleSetting(titleSetting);
        }
        return reqVO;
    }

    /**
     * 已部署的模型是否已经带上我们要的标题设置。
     *
     * <p>幂等判据不能只看 {@code deploymentId != null}：加标题模板之前部署过的模型
     * 每次启动都会被判成「已部署，跳过」，于是新增的 titleSetting 永远补不上——
     * 实测踩到过一次，现象是重启后待办标题还是老的。
     */

    /**
     * 比较 BPMN 内容前的归一化：统一换行、去掉每行首尾空白。
     *
     * <p>不做 XML 语义比较——资源文件是我们自己维护的，排版差异不该触发部署，
     * 但标签、属性、文本的任何改动都必须触发。
     *
     * @param xml 原始文本
     * @return 归一化后的文本
     */

    /**
     * 模型元信息是否与当前 BPMN 资源一致：标题模板 + 内容指纹。
     *
     * <p>为什么不用「读部署产物逐行比较」：Flowable 部署时会把资源名规范化成
     * {@code foray_task_accept.bpmn}（去掉目录、改扩展名），按原始路径
     * {@code bpmn/foray_task_accept.bpmn20.xml} 取资源直接抛异常，被 catch 成「不一致」，
     * 于是每次启动都重新部署一次——阶段 6 在真机上发现：本地库累积到 29 个版本、
     * NAS 上两次启动就两个版本，全是这么来的。就算路径对上，yudao 部署时也会重写 XML
     * （实测 2390 → 2366 字节），逐行比较同样不可靠。
     *
     * <p>所以把 BPMN 内容的 sha256 写进模型描述，启动时比指纹：改了就重部署，没改就跳过。
     */
    private boolean metadataMatches(Model existing, DeploySpec spec, String bpmnXml) {
        // META_INFO_ 存在 BpmProcessDefinitionInfoDO 里，主键是**流程定义编号**（ACT_RE_PROCDEF.ID_），
        // 不是 deploymentId —— 一开始传 deploymentId 查，永远返回 null，于是每次启动都重新部署。
        String processDefinitionId = findProcessDefinitionId(existing.getDeploymentId());
        if (processDefinitionId == null) {
            return false;
        }
        BpmProcessDefinitionInfoDO info = processDefinitionService.getProcessDefinitionInfo(processDefinitionId);
        if (info == null) {
            return false;
        }
        if (!titleMatches(info, spec)) {
            return false;
        }
        String description = info.getDescription();
        return description != null && description.contains(deployFingerprint(bpmnXml));
    }

    private boolean titleMatches(BpmProcessDefinitionInfoDO info, DeploySpec spec) {
        if (spec.titleTemplate() == null) {
            return true;
        }
        BpmModelMetaInfoVO.TitleSetting titleSetting = info.getTitleSetting();
        return titleSetting != null
                && Boolean.TRUE.equals(titleSetting.getEnable())
                && spec.titleTemplate().equals(titleSetting.getTitle());
    }

    /**
     * BPMN 内容指纹。
     *
     * @param bpmnXml 已替换占位符的流程 XML
     * @return {@code sha256:<hex>}；拿不到算法时返回固定串（等价于每次都重新部署）
     */
    private static String deployFingerprint(String bpmnXml) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(bpmnXml.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("sha256:");
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            return "sha256:unavailable";
        }
    }

    /**
     * 按部署编号找最新的流程定义编号（一次部署可能产生多个版本，取最新一条）。
     *
     * @param deploymentId 部署编号
     * @return 流程定义编号；找不到返回 {@code null}
     */
    private String findProcessDefinitionId(String deploymentId) {
        if (deploymentId == null) {
            return null;
        }
        org.flowable.engine.repository.ProcessDefinition definition = repositoryService
                .createProcessDefinitionQuery().deploymentId(deploymentId).latestVersion().singleResult();
        return definition == null ? null : definition.getId();
    }

    /**
     * 启动期部署的操作人编号：yudao 内置超管。
     */
    private static final Long DEPLOY_OPERATOR_USER_ID = 1L;

    /**
     * 流程定义归属的租户编号，与 {@code ForayTenantContextFilter} 保持一致。
     */
    private static final Long FORAY_TENANT_ID = 1L;

    private Model findModel(String key) {
        Model model = repositoryService.createModelQuery().modelKey(key).singleResult();
        return model;
    }

    private String readResource(String location) throws IOException {
        ClassPathResource resource = new ClassPathResource(location);
        if (!resource.exists()) {
            throw new IOException("流程文件不存在：" + location);
        }
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 一条流程的部署信息。
     *
     * @param resource   classpath 路径
     * @param name       流程名称（在流程设计器里显示）
     * @param createPath 业务表单的发起路由（CUSTOM 表单必填，否则部署校验不过）
     * @param viewPath   业务表单的查看路由（CUSTOM 表单必填，否则部署校验不过）
     */
    /**
     * 部署信息。
     *
     * <p>{@code titleTemplate} 是 yudao 的「流程实例自定义标题」模板（{@code titleSetting.title}），
     * 里面的 {@code {变量名}} 会按流程变量替换。不配的话待办列表只显示流程定义名
     * （「Foray 事项验收」），组长根本看不出要验收的是哪一条事项——实测踩到过。
     *
     * @param resource      流程定义 XML 的 classpath 路径
     * @param name          流程定义名称
     * @param createPath    业务表单的发起路由
     * @param viewPath      业务表单的查看路由
     * @param titleTemplate 流程实例标题模板，可为 null（回到默认标题）
     */
    private record DeploySpec(String resource, String name, String createPath, String viewPath,
                              String titleTemplate) {
    }

}