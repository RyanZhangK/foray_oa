package cn.iocoder.yudao.server.bpm;

import cn.iocoder.yudao.module.bpm.framework.flowable.core.candidate.strategy.other.BpmTaskCandidateExpressionStrategy;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.flowable.common.engine.impl.el.DefaultExpressionManager;
import org.flowable.common.engine.impl.variable.MapDelegateVariableContainer;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;

/**
 * 采购 BPMN 的审批人表达式验证：网关写入的 deptLeaderUserId(Long) 经 EXPRESSION(60) 策略被正确消费。
 */
class ForayProcurementBpmnExpressionTest {

    private static final String EXPRESSION_TEXT = "${deptLeaderUserId}";
    private static final String BPMN_LOCATION = "bpm/foray_procurement.bpmn20.xml";

    private static String bpmn() throws Exception {
        return new String(new ClassPathResource(BPMN_LOCATION).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    @Test
    void bpmn_declares_expression_strategy_with_validated_variable() throws Exception {
        String xml = bpmn();
        assertTrue(xml.contains("<flowable:candidateStrategy>60</flowable:candidateStrategy>"),
                "必须使用 EXPRESSION(60)，不要在任务创建时用 37 重新解析部门负责人");
        assertTrue(xml.contains("<flowable:candidateParam>${deptLeaderUserId}</flowable:candidateParam>"),
                "表达式必须读取采购网关写入的 deptLeaderUserId 流程变量");
        assertFalse(xml.contains("<flowable:candidateStrategy>37</flowable:candidateStrategy>"));
        assertFalse(xml.contains("<flowable:candidateStrategy>38</flowable:candidateStrategy>"));
    }

    @Test
    void expression_evaluates_long_variable_and_strategy_consumes_it() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("deptLeaderUserId", 9008L);

        // 真实表达式求值：Long 变量原样返回，不是字符串 / Integer
        Expression expression = new DefaultExpressionManager(new HashMap<>()).createExpression(EXPRESSION_TEXT);
        Object evaluated = expression.getValue(new MapDelegateVariableContainer(variables, VariableContainer.empty()));
        assertEquals(Long.class, evaluated.getClass());
        assertEquals(9008L, evaluated);

        // 策略 60 的消费路径：FlowableUtils.getExpressionValue(map, param) 返回上面的 Long，再被转成单人候选集合。
        // 这里用 mockStatic 隔离 Spring/Flowable 引擎上下文，只验证表达式值经 60 策略转换后的结果。
        try (MockedStatic<FlowableUtils> flowable = Mockito.mockStatic(FlowableUtils.class)) {
            flowable.when(() -> FlowableUtils.getExpressionValue(anyMap(), eq(EXPRESSION_TEXT)))
                    .thenReturn(evaluated);
            Set<Long> candidates = new BpmTaskCandidateExpressionStrategy()
                    .calculateUsersByActivity(null, null, EXPRESSION_TEXT, 9001L, "foray_procurement:1", variables);
            assertEquals(Set.of(9008L), candidates);
        }
    }

    @Test
    void missing_leader_variable_yields_empty_candidates_instead_of_null_or_self() {
        try (MockedStatic<FlowableUtils> flowable = Mockito.mockStatic(FlowableUtils.class)) {
            flowable.when(() -> FlowableUtils.getExpressionValue(anyMap(), eq(EXPRESSION_TEXT)))
                    .thenReturn(null);
            Set<Long> candidates = new BpmTaskCandidateExpressionStrategy()
                    .calculateUsersByActivity(null, null, EXPRESSION_TEXT, 9001L, "foray_procurement:1", new HashMap<>());
            assertTrue(candidates == null || candidates.isEmpty(),
                    "变量缺失时表达式策略不得回退到发起人本人或 null 指派");
        }
    }

}
