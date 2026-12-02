package cn.iocoder.yudao.server.bpm;

import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelFormTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelTypeEnum;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.Model;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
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
 *     <li>按 {@code <process id>} 判重：已存在同名 Model 就跳过，<b>不会每次重启都升版本</b>；</li>
 *     <li>部署失败只记 ERROR 不阻断启动——流程没配好不该让整个服务起不来。</li>
 * </ul>
 *
 * <p><b>与手工流程模型的共存</b>：若之后有人在后台为该 key 建了模型并改版，
 * 这里的判重会命中并跳过，不会覆盖人工配置。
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
            // 判重：已经建过同名 Model 就跳过，避免重启导致版本号一路涨
            Model existing = repositoryService.createModelQuery().modelKey(key).singleResult();
            if (existing != null) {
                log.info("[deployQuietly][流程模型 {} 已存在（id={}），跳过部署]", key, existing.getId());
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
            saveReqVO.setDescription("Foray 自动导入：" + fileName);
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