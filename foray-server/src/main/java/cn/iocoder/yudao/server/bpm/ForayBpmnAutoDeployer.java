package cn.iocoder.yudao.server.bpm;

import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelFormTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelTypeEnum;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelMetaInfoVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import cn.iocoder.yudao.module.bpm.convert.definition.BpmModelConvert;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.Model;
import org.flowable.engine.repository.ProcessDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动时把 classpath 里的 BPMN 文件导入并发布到 yudao BPM。
 *
 * <p><b>为什么需要它</b>：yudao 的流程定义只能通过后台「流程模型」手工创建并发布。
 * 我们的采购审批流程 {@code bpm/foray_procurement.bpmn20.xml} 是随 jar 一起发布的，
 * 新环境如果没人去后台点一遍，{@code ProcurementBpmGateway#startProcess} 会抛
 * 「流程定义不存在」，表现为「提交采购申请失败」。
 *
 * <p><b>为什么走 BpmModelService 而不是直接 repositoryService.deploy</b>：
 * {@code BpmProcessInstanceServiceImpl#createProcessInstance0} 在流程定义之后还要检查
 * {@code bpm_process_definition_info} 扩展表；只部署到 Flowable、不写扩展表的话，
 * 依然会报「流程定义不存在」。{@code BpmModelService#importModel + deployModel}
 * 是 yudao 官方的完整路径：建 Model → 存 BPMN → 部署 → 写扩展表 → 挂起旧版本。
 *
 * <p><b>行为</b>：
 * <ul>
 *     <li>扫描 {@code yudao.bpm.auto-deploy.locations}（默认 {@code classpath*:bpm/*.bpmn20.xml}）；</li>
 *     <li>按 {@code <process id>} 判重：已存在同名 Model 时，<b>不无条件跳过也不无条件覆盖</b>：
 *     <ul>
 *         <li>模型 description 必须是本程序导入时写的 {@code Foray 自动导入：<文件名>}，且负责人仍包含
 *         自动导入账号；否则视为自定义/已接手模型，保留不动；</li>
 *         <li>当前模型 BPMN 必须与本程序已知的旧版 BPMN 内容指纹（SHA-256，换行归一）完全一致，才自动升级
 *         并调用 {@code deployModel} 发布新版本——description 本身不能证明模型没被手工改过；</li>
 *         <li>当前 BPMN 已与 classpath 新版本一致：仅当当前关联的流程定义资源也确实是新内容时才跳过，
 *         保证重复启动幂等；若上次升级中途失败（源已更新但未发布）则补发布，不重复升版本；</li>
 *         <li>与已知旧版/新版本都不一致的 BPMN 一律视为人工自定义，保留原样。</li>
 *     </ul>
 *     升级只发布新的流程定义版本，并通过 yudao 的 {@code deployModel} 挂起旧定义；<b>不会迁移运行中的旧实例</b>，
 *     旧版已生成的任务（包括旧版 37 策略漏指派的 assignee=NULL）保持原样，不假定自动恢复。</li>
 *     <li>部署失败只记 ERROR 不阻断启动——流程没配好不该让整个服务起不来。</li>
 * </ul>
 *
 * <p><b>与手工流程模型的共存</b>：若之后有人在后台为该 key 建了模型并改版，
 * description 与已知旧版 XML 任一项不匹配即跳过，不会覆盖人工配置。
 *
 * <p><b>开关</b>：{@code yudao.bpm.auto-deploy.enabled=false} 可整体关闭（默认开启）。
 *
 * @author foray
 */
@Slf4j
@Component
public class ForayBpmnAutoDeployer implements ApplicationRunner {

    private static final Pattern PROCESS_ID = Pattern.compile("<process\\s+[^>]*id=\"([^\"]+)\"");

    /**
     * 自动导入的流程模型归属账号（yudao 内置的「芋道源码」管理员，id=1）。
     *
     * <p>{@code deployModel} 会校验该用户是否在模型的 {@code managerUserIds} 里；
     * 自动导入时没有登录态，固定用管理员作为模型负责人，方便之后在后台「流程模型」里接手修改。
     */
    private static final Long MODEL_MANAGER_USER_ID = 1L;

    /**
     * 本程序自动导入模型时写入的 description 前缀，后接 BPMN 文件名。
     */
    static final String AUTO_IMPORT_DESCRIPTION_PREFIX = "Foray 自动导入：";

    /**
     * 已知旧版采购 BPMN 的规范化内容指纹（SHA-256，UTF-8、CRLF→LF、去首尾空白）。
     *
     * <ul>
     *     <li>9cb5656：首版，candidateStrategy=38、flowable:assignee=${deptLeaderUserId}（38 的 param 格式非法，
     *     实际部署会失败，但手工导入过的环境可能存在）；</li>
     *     <li>3077b07：candidateStrategy=37、candidateParam=1，即 L58/L59「本部门无负责人时无法指派」的旧版。</li>
     * </ul>
     * 只认这两个内容指纹：任何其它内容（哪怕 description 还是自动导入标记）都视为人工修改，不自动升级。
     */
    static final Set<String> KNOWN_LEGACY_BPMN_SHA256 = Set.of(
            "981699e279bab2f7697b6cba882cfafb974b220de296eb5528818a184815e407",
            "c46233cdfe6d245c3add3917a39e4255901e5132643e7b6c3f41285fbb743923");

    private final RepositoryService repositoryService;
    private final BpmModelService bpmModelService;

    /**
     * 是否开启自动部署。默认开启：新环境开箱即用。
     */
    @Value("${yudao.bpm.auto-deploy.enabled:true}")
    private boolean enabled;

    /**
     * BPMN 资源位置，支持 Spring 通配符（{@code classpath*:} 会扫描所有 jar）。
     */
    @Value("${yudao.bpm.auto-deploy.locations:classpath*:bpm/*.bpmn20.xml}")
    private String locations;

    public ForayBpmnAutoDeployer(RepositoryService repositoryService, BpmModelService bpmModelService) {
        this.repositoryService = repositoryService;
        this.bpmModelService = bpmModelService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("[run][yudao.bpm.auto-deploy.enabled=false，跳过 BPMN 自动部署]");
            return;
        }
        Resource[] resources;
        try {
            resources = new PathMatchingResourcePatternResolver().getResources(locations);
        } catch (IOException ex) {
            log.error("[run][扫描 BPMN 失败，locations={}]", locations, ex);
            return;
        }
        if (resources.length == 0) {
            log.info("[run][未找到任何 BPMN 文件，locations={}]", locations);
            return;
        }
        // 按文件名排序，保证部署顺序稳定、日志可读
        List<Resource> ordered = Arrays.stream(resources)
                .sorted(Comparator.comparing(r -> String.valueOf(r.getFilename())))
                .toList();
        for (Resource resource : ordered) {
            deployQuietly(resource);
        }
    }

    private void deployQuietly(Resource resource) {
        String fileName = resource.getFilename();
        try {
            String xml = readXml(resource);
            Matcher matcher = PROCESS_ID.matcher(xml);
            if (!matcher.find()) {
                log.error("[deployQuietly][{} 里找不到 <process id=\"...\">，跳过]", fileName);
                return;
            }
            String key = matcher.group(1);
            // yudao 要求 Model 的 name 与 BPMN 里 <process name="..."> 完全一致，否则部署报
            // PROCESS_DEFINITION_NAME_NOT_MATCH。这里从 XML 里一并取出来，避免硬编码两份。
            String processName = peekAttr(xml, "<process\\s+[^>]*name=\"([^\"]*)\"");
            // 已存在同名 Model：只有「本程序自动导入 + 已确认的旧版内容」才升级，见 upgradeIfLegacy
            Model existing = repositoryService.createModelQuery().modelKey(key).singleResult();
            if (existing != null) {
                upgradeIfLegacy(existing, key, fileName, xml);
                return;
            }
            // importModel：建 Model + 存 BPMN；deployModel：部署 + 写 bpm_process_definition_info + 挂起旧版本
            //
            // 三个必填项按 yudao 的校验补齐（缺任何一个 deployModel 都会失败）：
            //   formType  CUSTOM(20)：业务表单，数据存业务表；NORMAL 会强制要求 formId 指向 bpm_form
            //   managerUserIds  必须包含 deployModel 传的 userId——validateModelManager 会用 CollUtil.contains 校验
            //   因此这里用发起人账号（ADMIN_USER_ID）作模型负责人，deployModel 也传同一个 id
            BpmModelSaveReqVO saveReqVO = new BpmModelSaveReqVO();
            saveReqVO.setName(processName != null && !processName.isBlank() ? processName : key);
            saveReqVO.setKey(key);
            saveReqVO.setCategory("foray");
            saveReqVO.setType(BpmModelTypeEnum.BPMN.getType());
            saveReqVO.setFormType(BpmModelFormTypeEnum.CUSTOM.getType());
            // CUSTOM 表单必须给出前端路由，否则 validateFormConfig 直接拒绝部署（yudao 强制要求）
            saveReqVO.setFormCustomCreatePath("/foray/procurement/create");
            saveReqVO.setFormCustomViewPath("/foray/procurement/view");
            saveReqVO.setVisible(Boolean.TRUE);
            saveReqVO.setDescription(AUTO_IMPORT_DESCRIPTION_PREFIX + fileName);
            saveReqVO.setManagerUserIds(Collections.singletonList(MODEL_MANAGER_USER_ID));
            saveReqVO.setBpmnXml(xml);
            String modelId = bpmModelService.importModel(saveReqVO);
            log.info("[deployQuietly][已导入流程模型 {}，modelId={}，开始发布]", key, modelId);
            bpmModelService.deployModel(MODEL_MANAGER_USER_ID, modelId);
            log.info("[deployQuietly][流程 {} 发布成功]", key);
        } catch (Exception ex) {
            // 部署失败不阻断启动：业务侧 submit 时会给出「流程定义不存在」的明确提示
            log.error("[deployQuietly][自动部署 {} 失败]", fileName, ex);
        }
    }

    /**
     * 已存在同名模型时的处理：仅升级「本程序自动导入且当前 BPMN 等于已知旧版内容」的模型。
     *
     * <p>升级语义：更新 Model 的 BPMN 源后调用 {@code deployModel} 发布新版本（新 deploymentId），
     * yudao 会挂起旧流程定义但保留旧实例在旧定义上运行；不会追改既有实例/任务。
     */
    private void upgradeIfLegacy(Model existing, String key, String fileName, String newXml) {
        String modelId = existing.getId();
        BpmModelMetaInfoVO metaInfo = BpmModelConvert.INSTANCE.parseMetaInfo(existing);
        String expectedDescription = AUTO_IMPORT_DESCRIPTION_PREFIX + fileName;
        if (metaInfo == null || !expectedDescription.equals(metaInfo.getDescription())) {
            log.info("[upgradeIfLegacy][流程模型 {}（id={}）非本程序自动导入（description 不匹配），保留自定义模型]",
                    key, modelId);
            return;
        }
        if (metaInfo.getManagerUserIds() == null || !metaInfo.getManagerUserIds().contains(MODEL_MANAGER_USER_ID)) {
            // deployModel 会校验 managerUserIds 必须包含 MODEL_MANAGER_USER_ID；负责人被改过说明已有人接手，
            // 保留模型避免「XML 已改但 deployModel 因非负责人失败」的半状态
            log.warn("[upgradeIfLegacy][流程模型 {}（id={}）负责人已不再是自动导入账号，保留自定义模型]",
                    key, modelId);
            return;
        }
        byte[] currentBytes = repositoryService.getModelEditorSource(modelId);
        String currentXml = currentBytes == null ? null : new String(currentBytes, StandardCharsets.UTF_8);
        if (isSameXml(currentXml, newXml)) {
            if (isDeployedXml(existing, key, newXml)) {
                log.info("[upgradeIfLegacy][流程模型 {}（id={}）已是当前版本且已发布，跳过]", key, modelId);
                return;
            }
            // 上次升级可能更新了模型源但 deployModel 失败：补发布，不重复升版本
            log.warn("[upgradeIfLegacy][流程模型 {}（id={}）源已是当前版本但尚未发布，补发布]", key, modelId);
            bpmModelService.deployModel(MODEL_MANAGER_USER_ID, modelId);
            return;
        }
        if (!isKnownLegacyXml(currentXml)) {
            log.warn("[upgradeIfLegacy][流程模型 {}（id={}）BPMN 与已知旧版不一致（可能被手工修改），保留自定义模型]",
                    key, modelId);
            return;
        }
        // 内容指纹确认是框架已知旧版：更新 BPMN 源 + 发布新版本。
        // 发布失败时尽力回滚模型源，避免留下「源已新、定义仍是旧版」的状态；下次启动仍会按旧版指纹重试。
        try {
            bpmModelService.updateModelBpmnXml(modelId, newXml);
            bpmModelService.deployModel(MODEL_MANAGER_USER_ID, modelId);
            log.info("[upgradeIfLegacy][流程模型 {}（id={}）已从已知旧版 BPMN 升级并发布新版本]", key, modelId);
        } catch (RuntimeException ex) {
            try {
                if (currentXml != null) {
                    bpmModelService.updateModelBpmnXml(modelId, currentXml);
                }
            } catch (RuntimeException restoreEx) {
                log.error("[upgradeIfLegacy][流程模型 {}（id={}）升级失败后回滚模型源失败]", key, modelId, restoreEx);
            }
            throw ex;
        }
    }

    /**
     * 模型当前关联的流程定义是否已经是指定 BPMN 内容（用于重复启动幂等判断）。
     */
    private boolean isDeployedXml(Model model, String key, String expectedXml) {
        if (model.getDeploymentId() == null) {
            return false;
        }
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .deploymentId(model.getDeploymentId())
                .processDefinitionKey(key)
                .singleResult();
        if (definition == null || definition.getDeploymentId() == null || definition.getResourceName() == null) {
            return false;
        }
        try (InputStream inputStream = repositoryService.getResourceAsStream(
                definition.getDeploymentId(), definition.getResourceName())) {
            if (inputStream == null) {
                return false;
            }
            String deployedXml = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            return isSameXml(deployedXml, expectedXml);
        } catch (Exception ex) {
            log.warn("[isDeployedXml][流程模型 {} 读取已部署资源失败，按未发布处理]", key, ex);
            return false;
        }
    }

    private static boolean isKnownLegacyXml(String xml) {
        String normalized = normalizeXml(xml);
        return normalized != null && KNOWN_LEGACY_BPMN_SHA256.contains(sha256(normalized));
    }

    private static boolean isSameXml(String left, String right) {
        String normalizedLeft = normalizeXml(left);
        String normalizedRight = normalizeXml(right);
        return normalizedLeft != null && normalizedLeft.equals(normalizedRight);
    }

    /**
     * 规范化 BPMN 文本：去 UTF-8 BOM、CRLF/CR 统一为 LF、去首尾空白。只容忍换行/首尾空白差异，不改内容。
     */
    static String normalizeXml(String xml) {
        if (xml == null) {
            return null;
        }
        String normalized = xml;
        if (normalized.startsWith("\uFEFF")) {
            normalized = normalized.substring(1);
        }
        normalized = normalized.replace("\r\n", "\n").replace('\r', '\n').trim();
        return normalized.isEmpty() ? null : normalized;
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private String readXml(Resource resource) throws IOException {
        try (InputStream inputStream = resource.getInputStream()) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 从 XML 文本里按正则取第一个捕获组，取不到返回 null。
     */
    private String peekAttr(String xml, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(xml);
        return matcher.find() ? matcher.group(1) : null;
    }

}