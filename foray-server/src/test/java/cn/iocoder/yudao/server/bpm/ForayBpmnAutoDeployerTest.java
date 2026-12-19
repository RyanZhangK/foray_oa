package cn.iocoder.yudao.server.bpm;

import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.Model;
import org.flowable.engine.repository.ModelQuery;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * ForayBpmnAutoDeployer 升级边界：只有「自动导入标记 + 已知旧版 BPMN 内容指纹」才自动升级，
 * 自定义模型保留，重复启动幂等，发布失败回滚模型源。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ForayBpmnAutoDeployerTest {

    private static final String KEY = "foray_procurement";
    private static final String RESOURCE_NAME = KEY + ".bpmn20.xml";
    private static final String DESCRIPTION = "Foray 自动导入：" + RESOURCE_NAME;

    @Mock
    private RepositoryService repositoryService;
    @Mock
    private BpmModelService bpmModelService;
    @Mock
    private ModelQuery modelQuery;

    private ForayBpmnAutoDeployer deployer;
    private String newXml;

    @BeforeEach
    void setUp() throws Exception {
        newXml = classpath("bpm/" + RESOURCE_NAME);
        deployer = new ForayBpmnAutoDeployer(repositoryService, bpmModelService);
        ReflectionTestUtils.setField(deployer, "enabled", true);
        ReflectionTestUtils.setField(deployer, "locations", "classpath*:bpm/" + RESOURCE_NAME);
    }

    private static String classpath(String path) throws Exception {
        return new String(new ClassPathResource(path).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String legacy(String version) throws Exception {
        return classpath("bpm-legacy/foray_procurement." + version + ".bpmn20.xml");
    }

    private Model existingModel(String id, String deploymentId, String description, List<Long> managers,
                                String sourceXml) {
        Model model = mock(Model.class);
        when(model.getId()).thenReturn(id);
        when(model.getDeploymentId()).thenReturn(deploymentId);
        when(model.getMetaInfo()).thenReturn("{\"description\":\"" + description
                + "\",\"managerUserIds\":" + managers + ",\"type\":20,\"formType\":20}");
        when(model.getCreateTime()).thenReturn(new Date(0L));
        when(repositoryService.createModelQuery()).thenReturn(modelQuery);
        when(modelQuery.modelKey(KEY)).thenReturn(modelQuery);
        when(modelQuery.singleResult()).thenReturn(model);
        when(repositoryService.getModelEditorSource(id))
                .thenReturn(sourceXml == null ? null : sourceXml.getBytes(StandardCharsets.UTF_8));
        return model;
    }

    private void deployedDefinition(String deploymentId, String deployedXml) {
        ProcessDefinition definition = mock(ProcessDefinition.class);
        lenient().when(definition.getDeploymentId()).thenReturn(deploymentId);
        lenient().when(definition.getResourceName()).thenReturn(RESOURCE_NAME);
        ProcessDefinitionQuery query = mock(ProcessDefinitionQuery.class);
        when(repositoryService.createProcessDefinitionQuery()).thenReturn(query);
        lenient().when(query.deploymentId(deploymentId)).thenReturn(query);
        lenient().when(query.processDefinitionKey(KEY)).thenReturn(query);
        lenient().when(query.singleResult()).thenReturn(definition);
        when(repositoryService.getResourceAsStream(deploymentId, RESOURCE_NAME))
                .thenAnswer(invocation -> new ByteArrayInputStream(deployedXml.getBytes(StandardCharsets.UTF_8)));
    }

    private void runDeployer() {
        deployer.run(new DefaultApplicationArguments());
    }

    @Test
    void known_legacy_fingerprints_match_committed_snapshots_and_crlf() throws Exception {
        assertEquals("981699e279bab2f7697b6cba882cfafb974b220de296eb5528818a184815e407",
                ForayBpmnAutoDeployer.sha256(ForayBpmnAutoDeployer.normalizeXml(legacy("v1"))));
        assertEquals("c46233cdfe6d245c3add3917a39e4255901e5132643e7b6c3f41285fbb743923",
                ForayBpmnAutoDeployer.sha256(ForayBpmnAutoDeployer.normalizeXml(legacy("v2"))));
        String v2 = legacy("v2");
        assertEquals(ForayBpmnAutoDeployer.normalizeXml(v2),
                ForayBpmnAutoDeployer.normalizeXml(v2.replace("\n", "\r\n")));
        assertTrue(ForayBpmnAutoDeployer.KNOWN_LEGACY_BPMN_SHA256.contains(
                ForayBpmnAutoDeployer.sha256(ForayBpmnAutoDeployer.normalizeXml(legacy("v1")))));
        assertTrue(ForayBpmnAutoDeployer.KNOWN_LEGACY_BPMN_SHA256.contains(
                ForayBpmnAutoDeployer.sha256(ForayBpmnAutoDeployer.normalizeXml(legacy("v2")))));
    }

    @Test
    void upgrades_known_legacy_v2_model_and_publishes_new_version() throws Exception {
        String v2 = legacy("v2");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), v2);
        deployedDefinition("dep-old", v2);

        runDeployer();

        ArgumentCaptor<String> xmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(bpmModelService).updateModelBpmnXml(eq("m1"), xmlCaptor.capture());
        verify(bpmModelService).deployModel(1L, "m1");
        verify(bpmModelService, never()).importModel(any());
        assertEquals(ForayBpmnAutoDeployer.normalizeXml(newXml),
                ForayBpmnAutoDeployer.normalizeXml(xmlCaptor.getValue()));
        assertTrue(xmlCaptor.getValue().contains("<flowable:candidateStrategy>60</flowable:candidateStrategy>"));
        assertTrue(xmlCaptor.getValue().contains("${deptLeaderUserId}"));
    }

    @Test
    void upgrades_known_legacy_v1_model() throws Exception {
        String v1 = legacy("v1");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), v1);
        deployedDefinition("dep-old", v1);

        runDeployer();

        verify(bpmModelService).updateModelBpmnXml(eq("m1"), any(String.class));
        verify(bpmModelService).deployModel(1L, "m1");
    }

    @Test
    void model_with_auto_description_but_edited_xml_is_preserved() throws Exception {
        String edited = legacy("v2").replace("采购申请审批流程（Foray）", "手工修改过的采购流程");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), edited);
        deployedDefinition("dep-old", edited);

        runDeployer();

        verifyNoInteractions(bpmModelService);
    }

    @Test
    void model_with_other_description_is_preserved_even_if_xml_matches_legacy() throws Exception {
        String v2 = legacy("v2");
        existingModel("m1", "dep-old", "手工维护流程", List.of(1L), v2);
        deployedDefinition("dep-old", v2);

        runDeployer();

        verifyNoInteractions(bpmModelService);
        verify(repositoryService, never()).getModelEditorSource(any());
    }

    @Test
    void model_whose_manager_was_taken_over_is_preserved() throws Exception {
        String v2 = legacy("v2");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(2L), v2);
        deployedDefinition("dep-old", v2);

        runDeployer();

        verifyNoInteractions(bpmModelService);
    }

    @Test
    void same_current_version_already_deployed_is_idempotent_across_restarts() {
        existingModel("m1", "dep-new", DESCRIPTION, List.of(1L), newXml);
        deployedDefinition("dep-new", newXml);

        runDeployer();
        runDeployer();

        verifyNoInteractions(bpmModelService);
        verify(repositoryService, never()).getResourceAsStream(eq("dep-old"), any());
    }

    @Test
    void current_source_but_old_deployment_redeploys_without_duplicate_source_update() throws Exception {
        String v2 = legacy("v2");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), newXml);
        deployedDefinition("dep-old", v2);

        runDeployer();

        verify(bpmModelService, never()).updateModelBpmnXml(any(), any());
        verify(bpmModelService).deployModel(1L, "m1");
        verify(bpmModelService, never()).importModel(any());
    }

    @Test
    void failed_upgrade_publish_rolls_back_model_source() throws Exception {
        String v2 = legacy("v2");
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), v2);
        deployedDefinition("dep-old", v2);
        doThrow(new RuntimeException("deploy boom")).when(bpmModelService).deployModel(1L, "m1");

        runDeployer();

        InOrder order = inOrder(bpmModelService);
        order.verify(bpmModelService).updateModelBpmnXml("m1", newXml);
        order.verify(bpmModelService).deployModel(1L, "m1");
        order.verify(bpmModelService).updateModelBpmnXml("m1", v2);
    }

    @Test
    void null_model_source_is_not_assumed_legacy() {
        existingModel("m1", "dep-old", DESCRIPTION, List.of(1L), null);
        deployedDefinition("dep-old", "");

        runDeployer();

        verifyNoInteractions(bpmModelService);
        verify(repositoryService, never()).getResourceAsStream(any(), any());
    }

}
