package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleTargetRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleTargetMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 考勤规则接口层测试（契约 {@code docs/dev/threshold-grades-api-contract.md}）。
 *
 * <p>Service 全部 mock：这里验证的是<b>接口层自己的责任</b>——
 * <ul>
 *   <li>Controller 把参数原样交给 Service、把结果原样包进 {@code CommonResult}；</li>
 *   <li>错误码按契约透传（默认档不可删）；</li>
 *   <li>VO 的校验注解真的生效（{@code grade} / {@code appliesTo} / 分钟上下限）；</li>
 *   <li>响应 JSON 的字段名、null 与空数组约定与契约一致——前端直接对着这份 JSON 写代码。</li>
 * </ul>
 * 规则语义（档位解析、请假折算、{@code changedFromCurrent}）在 Service 层，不在本测试里重复验证。
 */
class ForayAttendanceRuleControllerTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    /**
     * 与生产对齐的 Jackson：
     * <ul>
     *   <li>挂 {@code JavaTimeModule}——不挂 {@code LocalDate} 直接抛 InvalidDefinitionException；
     *       POJO 上 {@code @JsonFormat(pattern="yyyy-MM-dd")} 局部生效（与 yudao 的
     *       {@code YudaoJacksonAutoConfiguration} 用同一种标准 {@code LocalDateSerializer} 一致）；</li>
     *   <li>{@code NON_NULL} 全局 inclusion——yudao 的 {@code JsonUtils#buildObjectMapper} 就是这个口径，
     *       所以 {@code deptId=null} 的字段会整体消失，而不是输出 {@code "deptId": null}。
     *       这条约定对前端有直接影响，必须在这里如实复现，而不是靠默认的 ALWAYS 假装「null 会输出」。</li>
     * </ul>
     */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();

    private final ForayAttendanceRuleService ruleService = mock(ForayAttendanceRuleService.class);
    private final ForayAttendanceRuleTargetMapper ruleTargetMapper = mock(ForayAttendanceRuleTargetMapper.class);
    private final AdminUserApi adminUserApi = mock(AdminUserApi.class);
    private final DeptApi deptApi = mock(DeptApi.class);
    private final ForayAttendanceRuleController controller = controller();

    @BeforeAll
    static void beforeAll() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void afterAll() {
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    private ForayAttendanceRuleController controller() {
        ForayAttendanceRuleController c = new ForayAttendanceRuleController();
        ReflectionTestUtils.setField(c, "ruleService", ruleService);
        // GET /list 现在由 Controller 自己批量补齐挂靠，所以这三个协作者也要注入
        ReflectionTestUtils.setField(c, "ruleTargetMapper", ruleTargetMapper);
        ReflectionTestUtils.setField(c, "adminUserApi", adminUserApi);
        ReflectionTestUtils.setField(c, "deptApi", deptApi);
        return c;
    }

    // ==================== GET /list ====================

    @Test
    @DisplayName("GET /list：原样返回 Service 列表，code=0")
    void getRuleList() {
        when(ruleService.getRuleList()).thenReturn(List.of(ruleDO(), rookieRuleDO()));

        CommonResult<List<ForayAttendanceRuleRespVO>> result = controller.getRuleList();

        assertEquals(2, result.getData().size());
        assertEquals("default", result.getData().get(0).getGrade());
        assertEquals(0, result.getCode());
        assertEquals(2, result.getData().size());
        verify(ruleService).getRuleList();
    }

    @Test
    @DisplayName("GET /list：appliesTo='ALL' 的档位 targets 是空数组而不是 null")
    void getRuleListTargetsNeverNull() {
        when(ruleService.getRuleList()).thenReturn(List.of(ruleDO()));

        List<ForayAttendanceRuleRespVO> list = controller.getRuleList().getData();

        assertNotNull(list.get(0).getTargets(), "targets 不允许为 null，契约要求空数组");
        assertTrue(list.get(0).getTargets().isEmpty());
        // convert 层回落：库里这两列有 NOT NULL DEFAULT，读到 null 只能说明数据异常
        assertNotNull(list.get(0).getGrade());
        assertNotNull(list.get(0).getAppliesTo());
    }

    @Test
    @DisplayName("GET /list：有挂靠的档位必须带回 targets，且 targetName 由批量查询补齐")
    void getRuleListFillsTargetsWithNames() {
        when(ruleService.getRuleList()).thenReturn(List.of(ruleDO(), rookieRuleDO()));
        // 挂靠行一次批量取回：userId=12 挂 rookie 档，deptId=103 也挂 rookie 档
        when(ruleTargetMapper.selectListByRuleIds(any())).thenReturn(List.of(
                targetDO(2L, "USER", 12L),
                targetDO(2L, "DEPT", 103L)));
        // 名字一次批量取回（按类型各一次），不再按行查
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of(adminUser(12L, "张三"))));
        when(deptApi.getDeptList(any())).thenReturn(CommonResult.success(List.of(dept(103L, "研发部门"))));

        List<ForayAttendanceRuleRespVO> list = controller.getRuleList().getData();

        ForayAttendanceRuleRespVO rookie = list.get(1);
        assertEquals(2, rookie.getId());
        assertEquals(2, rookie.getTargets().size(), "有挂靠的档位 target 数必须与库里一致");
        assertEquals("USER", rookie.getTargets().get(0).getTargetType());
        assertEquals(12L, rookie.getTargets().get(0).getTargetId());
        assertEquals("张三", rookie.getTargets().get(0).getTargetName(), "targetName 必须补上，否则页面只能显示裸 id");
        assertEquals("DEPT", rookie.getTargets().get(1).getTargetType());
        assertEquals("研发部门", rookie.getTargets().get(1).getTargetName());
        // ALL 档没有挂靠，仍是空数组
        assertTrue(list.get(0).getTargets().isEmpty());
    }

    @Test
    @DisplayName("GET /list：挂靠查询是批量的——规则再多也只查一次挂靠、每类名字查一次")
    void getRuleListIsBatchNotPerRule() {
        // 20 条规则各挂 1 个用户：如果是逐条查，这里会出现 20 次 selectListByRuleId / selectRuleIdsByUser
        List<ForayAttendanceRuleDO> rules = new ArrayList<>();
        List<ForayAttendanceRuleTargetDO> targets = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            rules.add(ForayAttendanceRuleDO.builder().id(i).grade("g" + i).requiredMinutesPerWeek(1800)
                    .appliesTo("USERS").priority(0).status(0).build());
            targets.add(targetDO(i, "USER", 1000 + i));
        }
        when(ruleService.getRuleList()).thenReturn(rules);
        when(ruleTargetMapper.selectListByRuleIds(any())).thenReturn(targets);
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of()));
        when(deptApi.getDeptList(any())).thenReturn(CommonResult.success(List.of()));

        List<ForayAttendanceRuleRespVO> list = controller.getRuleList().getData();

        assertEquals(20, list.size());
        // 全部规则共享同一份批量结果：一次查询，而不是 20 次
        verify(ruleTargetMapper, times(1)).selectListByRuleIds(any());
        verify(adminUserApi, times(1)).getUserList(any());
        // 没有任何 DEPT 挂靠时连部门接口都不该调（空集合不发 RPC）
        verify(deptApi, never()).getDeptList(any());
        verify(ruleTargetMapper, never()).selectListByRuleId(anyLong());
        list.forEach(rule -> assertEquals(1, rule.getTargets().size()));
    }

    @Test
    @DisplayName("GET /list：挂靠的人已被删除时给出占位名，而不是留 null 让页面显示裸 id")
    void getRuleListMarksDanglingTarget() {
        when(ruleService.getRuleList()).thenReturn(List.of(rookieRuleDO()));
        when(ruleTargetMapper.selectListByRuleIds(any())).thenReturn(List.of(targetDO(2L, "USER", 999L)));
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of()));
        when(deptApi.getDeptList(any())).thenReturn(CommonResult.success(List.of()));

        ForayAttendanceRuleTargetRespVO target = controller.getRuleList().getData().get(0).getTargets().get(0);

        assertEquals(999L, target.getTargetId());
        assertNotNull(target.getTargetName(), "失效挂靠也要有可读的名字，否则运营分不清是哪个已删用户");
        assertTrue(target.getTargetName().contains("999"));
    }

    // ==================== POST ====================

    @Test
    @DisplayName("POST：把请求体原样交给 Service，返回新建编号")
    void createRule() {
        when(ruleService.createRule(any(ForayAttendanceRuleSaveReqVO.class))).thenReturn(42L);

        CommonResult<Long> result = controller.createRule(newRuleSaveReqVO());

        assertEquals(0, result.getCode());
        assertEquals(42L, result.getData());
        verify(ruleService).createRule(any(ForayAttendanceRuleSaveReqVO.class));
    }

    @Test
    @DisplayName("POST：合法请求体没有校验错误")
    void createRulePayloadPassesValidation() {
        assertTrue(validator.validate(newRuleSaveReqVO()).isEmpty());
    }

    @Test
    @DisplayName("POST：minutesPerWeek=0 被参数校验拦下（@Min(1)）")
    void minutesPerWeekLowerBound() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setRequiredMinutesPerWeek(0);
        assertStatusCode("requiredMinutesPerWeek", reqVO,
                "0 分钟门槛等于人人自动达标，必须被 @Min(1) 拦下");
    }

    @Test
    @DisplayName("POST：minutesPerWeek=10081 超过一周分钟数被拦下（@Max(10080)）")
    void minutesPerWeekUpperBound() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setRequiredMinutesPerWeek(10081);
        assertStatusCode("requiredMinutesPerWeek", reqVO,
                "每分钟上限是 10080（7×24×60），超过必须拒绝");
        // 边界值 10080 本身合法
        reqVO.setRequiredMinutesPerWeek(10080);
        assertTrue(validator.validate(reqVO).isEmpty());
    }

    @Test
    @DisplayName("POST：appliesTo 只接受 ALL / USERS / DEPTS")
    void appliesToInEnum() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setAppliesTo("EVERYONE");
        assertStatusCode("appliesTo", reqVO, "适用范围非法值必须被 @InEnum 拦下");
        for (String ok : List.of("ALL", "USERS", "DEPTS")) {
            reqVO.setAppliesTo(ok);
            assertTrue(validator.validate(reqVO).isEmpty(), ok + " 应当合法");
        }
    }

    @Test
    @DisplayName("POST：grade 为空或超 32 字符被拦下")
    void gradeNotBlankAndSized() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setGrade(" ");
        assertStatusCode("grade", reqVO, "档位键不能为空白");
        reqVO.setGrade("g".repeat(33));
        assertStatusCode("grade", reqVO, "档位键长度上限 32");
        reqVO.setGrade("g".repeat(32));
        assertTrue(validator.validate(reqVO).isEmpty());
    }

    @Test
    @DisplayName("POST：挂靠项只接受 USER / DEPT，targetId 不能为空")
    void targetValidation() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setAppliesTo("USERS");

        reqVO.getTargets().get(0).setTargetType("POST");
        assertConstraintFailsOnField("targetType", reqVO,
                "挂靠类型非法值必须被 @InEnum 拦下");

        reqVO.getTargets().get(0).setTargetType("USER");
        reqVO.getTargets().get(0).setTargetId(null);
        assertConstraintFailsOnField("targetId", reqVO, "挂靠目标编号不能为空");

        reqVO.getTargets().get(0).setTargetId(12L);
        assertTrue(validator.validate(reqVO).isEmpty());
    }

    @Test
    @DisplayName("POST：appliesTo='ALL' 但带了挂靠项——接口层不拦，交给 Service 报 1030001054")
    void targetsWithAllPassesControllerThenServiceRejects() {
        // 契约 §2.2 把这条规则放在 Service（要连带清空/校验挂靠行），Controller 只做字段级校验
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setAppliesTo("ALL");
        assertTrue(validator.validate(reqVO).isEmpty());
    }

    // ==================== PUT ====================

    @Test
    @DisplayName("PUT：全量覆盖，把请求体原样交给 Service")
    void updateRule() {
        ForayAttendanceRuleSaveReqVO reqVO = newRuleSaveReqVO();
        reqVO.setId(2L);

        CommonResult<Boolean> result = controller.updateRule(reqVO);

        assertEquals(0, result.getCode());
        assertEquals(Boolean.TRUE, result.getData());
        verify(ruleService).updateRule(reqVO);
    }

    // ==================== DELETE ====================

    @Test
    @DisplayName("DELETE：正常删除返回 true")
    void deleteRule() {
        CommonResult<Boolean> result = controller.deleteRule(7L);

        assertEquals(0, result.getCode());
        assertEquals(Boolean.TRUE, result.getData());
        verify(ruleService).deleteRule(7L);
    }

    @Test
    @DisplayName("DELETE：默认档不可删——错误码原样透传（1030001053）")
    void deleteDefaultRuleRejected() {
        doThrow(ServiceException.class).when(ruleService).deleteRule(1L);

        // Service 层拦截；接口层不吞异常、不改错误码
        assertThrows(ServiceException.class, () -> controller.deleteRule(1L));

        // 错误码本身的契约值（前端会按 code 做提示分叉）
        assertEquals(1_030_001_053, ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE.getCode());
        assertEquals("默认档位不允许删除", ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE.getMsg());
    }

    @Test
    @DisplayName("DELETE：weekStart 缺省传 null 给 Service，由 Service 归一化到本周")
    void effectPreviewDefaultsWeekStart() {
        when(ruleService.getEffectPreview(null)).thenReturn(previewRespVO());

        CommonResult<ForayAttendanceRuleEffectPreviewRespVO> result = controller.getEffectPreview(null);

        assertEquals(0, result.getCode());
        verify(ruleService).getEffectPreview(null);
    }

    // ==================== GET /effect-preview ====================

    @Test
    @DisplayName("GET /effect-preview：传入非周一日期原样交给 Service（归一化在 Service）")
    void effectPreviewPassesWeekStart() {
        LocalDate wednesday = LocalDate.of(2026, 12, 9);
        when(ruleService.getEffectPreview(wednesday)).thenReturn(previewRespVO());

        ForayAttendanceRuleEffectPreviewRespVO data = controller.getEffectPreview(wednesday).getData();

        assertEquals(LocalDate.of(2026, 12, 7), data.getWeekStartDate(), "返回的是归一化后的周一");
        verify(ruleService).getEffectPreview(wednesday);
    }

    @Test
    @DisplayName("GET /effect-preview：结构完整——rows/summary 非 null，row 字段齐全，summary 三个数都在")
    void effectPreviewStructure() {
        when(ruleService.getEffectPreview(any())).thenReturn(previewRespVO());

        ForayAttendanceRuleEffectPreviewRespVO data = controller.getEffectPreview(LocalDate.of(2026, 12, 7)).getData();

        assertNotNull(data.getWeekStartDate());
        assertNotNull(data.getRows());
        assertNotNull(data.getSummary());
        ForayAttendanceRuleEffectPreviewRespVO.Row row = data.getRows().get(0);
        assertNotNull(row.getUserId());
        assertNotNull(row.getNickname());
        assertNotNull(row.getGrade());
        assertNotNull(row.getMatchedBy());
        assertNotNull(row.getRequiredMinutes());
        assertNotNull(row.getBaseRequiredMinutes());
        assertNotNull(row.getLeaveWorkdays());
        assertNotNull(row.getWorkedMinutes());
        assertNotNull(row.getMetRequired());
        assertNotNull(data.getSummary().getTotal());
        assertNotNull(data.getSummary().getMetAbove1800());
        assertNotNull(data.getSummary().getChangedFromCurrent());
    }

    @Test
    @DisplayName("GET /effect-preview：无人参与时 rows 是空数组而不是 null")
    void effectPreviewEmptyRows() {
        when(ruleService.getEffectPreview(any())).thenReturn(
                ForayAttendanceRuleEffectPreviewRespVO.builder()
                        .weekStartDate(LocalDate.of(2026, 12, 7))
                        .rows(new ArrayList<>())
                        .summary(new ForayAttendanceRuleEffectPreviewRespVO.Summary(0, 0, 0))
                        .build());

        ForayAttendanceRuleEffectPreviewRespVO data = controller.getEffectPreview(null).getData();

        assertNotNull(data.getRows());
        assertTrue(data.getRows().isEmpty());
        assertEquals(0, data.getSummary().getTotal());
    }

    @Test
    @DisplayName("GET（无后缀，保留接口）：返回当前生效的默认档")
    void getEffectiveRule() {
        when(ruleService.getEffectiveRule()).thenReturn(ruleDO());

        CommonResult<ForayAttendanceRuleRespVO> result = controller.getEffectiveRule();

        assertEquals(0, result.getCode());
        assertEquals("default", result.getData().getGrade());
        assertNotNull(result.getData().getTargets());
    }

    // ==================== 序列化契约（前端直接照着写代码） ====================

    @Test
    @DisplayName("序列化：GET /list 的 JSON 结构与契约 §2.1 一致")
    void serializeListResponse() throws Exception {
        when(ruleService.getRuleList()).thenReturn(List.of(ruleDO(), rookieRuleDO()));

        JsonNode json = MAPPER.valueToTree(controller.getRuleList().getData());

        JsonNode first = json.get(0);
        Set<String> keys = fieldNames(first);
        assertTrue(keys.containsAll(List.of("id", "name", "grade", "requiredMinutesPerWeek", "requiredHours",
                "appliesTo", "priority", "status", "remark", "targets")), "契约 §2.1 的字段必须全部出现：" + keys);
        assertTrue(first.get("targets").isArray(), "targets 必须是数组");
        assertEquals(0, first.get("targets").size());
        // requiredHours 是 BigDecimal。Spring/Jackson 生产配置（yudao 的 JacksonAutoConfiguration）会按 plain
        // 输出 "30.0000"；这里的裸 MAPPER 没开 WRITE_BIGDECIMAL_AS_PLAIN，会写成 3E+1——那是测试工具的配置差异，
        // 不是接口行为差异，所以这里只断言数值，序列化形态交给联调时的真实响应体核对。
        assertEquals(0, new BigDecimal("30.0000").compareTo(first.get("requiredHours").decimalValue()),
                "requiredHours 应当等于分钟数 / 60");
    }

    @Test
    @DisplayName("序列化：GET /effect-preview 的 JSON 结构与契约 §2.3 一致")
    void serializeEffectPreviewResponse() throws Exception {
        when(ruleService.getEffectPreview(any())).thenReturn(previewRespVO());

        JsonNode json = MAPPER.valueToTree(controller.getEffectPreview(null).getData());

        assertEquals("2026-12-07", json.get("weekStartDate").asText());
        JsonNode row = json.get("rows").get(0);
        assertTrue(fieldNames(row).containsAll(List.of("userId", "nickname", "deptId", "deptName", "grade",
                "matchedBy", "requiredMinutes", "baseRequiredMinutes", "leaveWorkdays", "workedMinutes",
                "metRequired")));
        JsonNode summary = json.get("summary");
        assertTrue(fieldNames(summary).containsAll(List.of("total", "metAbove1800", "changedFromCurrent")));
    }

    @Test
    @DisplayName("序列化：NON_NULL 口径——deptId/deptName 为 null 时字段整体消失，targets 空数组照常输出")
    void serializeNonNullConvention() throws Exception {
        when(ruleService.getRuleList()).thenReturn(List.of(ruleDO()));
        String listJson = MAPPER.writeValueAsString(controller.getRuleList());

        when(ruleService.getEffectPreview(any())).thenReturn(ForayAttendanceRuleEffectPreviewRespVO.builder()
                .weekStartDate(LocalDate.of(2026, 12, 7))
                .rows(List.of(ForayAttendanceRuleEffectPreviewRespVO.Row.builder()
                        .userId(2L).nickname("无部门").deptId(null).deptName(null)
                        .grade("default").matchedBy("ALL").requiredMinutes(1800).baseRequiredMinutes(1800)
                        .leaveWorkdays(0).workedMinutes(0).metRequired(false).build()))
                .summary(new ForayAttendanceRuleEffectPreviewRespVO.Summary(1, 0, 0))
                .build());
        String previewJson = MAPPER.writeValueAsString(controller.getEffectPreview(null));

        // 空数组 vs null：契约要求 targets 是 []，不是消失也不是 null
        assertTrue(listJson.contains("\"targets\":[]"), listJson);
        // null 字段整体消失：前端必须用 `deptId ?? ...` 或可选链，不能假设它会以 null 出现
        assertFalse(previewJson.contains("\"deptId\""), previewJson);
        assertFalse(previewJson.contains("\"deptName\""), previewJson);
        assertTrue(previewJson.contains("\"metRequired\":false"), previewJson);
        assertTrue(previewJson.contains("\"weekStartDate\":\"2026-12-07\""), previewJson);
        // 探针：把给前端的示例打出来，方便报告直接引用真实输出
        System.out.println("SAMPLE_LIST=" + listJson);
        System.out.println("SAMPLE_PREVIEW=" + previewJson);
    }

    @Test
    @DisplayName("周视图：baseRequiredMinutes 为 NULL 的历史快照回落到折算后阈值（线上 13 行老数据）")
    void weekRespFallsBackBaseMinutes() {
        ForayAttendanceWeeklySummaryDO legacy = new ForayAttendanceWeeklySummaryDO();
        legacy.setRequiredMinutesPerWeek(1440);
        legacy.setBaseRequiredMinutesPerWeek(null);

        ForayAttendanceWeekRespVO respVO = ForayAttendanceConvert.convert(legacy);

        assertEquals(1440, respVO.getBaseRequiredMinutes());
        assertEquals(1440, respVO.getRequiredMinutesPerWeek(), "既有字段语义不变");
    }

    // ==================== helpers ====================

    private void assertStatusCode(String expectedPath, Object bean, String message) {
        Set<ConstraintViolation<Object>> violations = validator.validate(bean);
        assertFalse(violations.isEmpty(), message);
        Set<String> paths = violations.stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
        assertTrue(paths.contains(expectedPath),
                message + "；实际违规字段=" + paths);
    }

    /**
     * 嵌套元素（{@code targets[0].targetType}）的 {@code @InEnum} 在 {@code api} 模块里、
     * 由 {@code ArrayValuable} 反射取枚举值——{@link Validator} 拿到的 path 是 {@code targets[0].targetType}。
     * 这里只断言「叶子字段名」命中，避免被 Bean Validation 与 Hibernate Validator 的 path 拼装差异卡住。
     */
    private void assertConstraintFailsOnField(String leafField, Object bean, String message) {
        Set<ConstraintViolation<Object>> violations = validator.validate(bean);
        assertFalse(violations.isEmpty(), message);
        Set<String> paths = violations.stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
        assertTrue(paths.stream().anyMatch(p -> p.endsWith(leafField)),
                message + "；实际违规字段=" + paths);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new java.util.HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static ForayAttendanceRuleSaveReqVO newRuleSaveReqVO() {
        return ForayAttendanceRuleSaveReqVO.builder()
                .name("新队员磨合期")
                .grade("rookie")
                .requiredMinutesPerWeek(1200)
                .appliesTo("USERS")
                .priority(10)
                .status(0)
                .remark("入队首月按 20 小时")
                .targets(List.of(ForayAttendanceRuleSaveReqVO.Target.builder().targetType("USER").targetId(12L).build()))
                .build();
    }

    private static ForayAttendanceRuleDO ruleDO() {
        ForayAttendanceRuleDO bean = new ForayAttendanceRuleDO();
        bean.setId(1L);
        bean.setName("默认周出勤要求");
        bean.setGrade("default");
        bean.setRequiredMinutesPerWeek(1800);
        bean.setAppliesTo("ALL");
        bean.setPriority(0);
        bean.setStatus(0);
        bean.setRemark("默认周出勤要求：不少于 30 小时");
        return bean;
    }

    private static ForayAttendanceRuleDO rookieRuleDO() {
        ForayAttendanceRuleDO bean = new ForayAttendanceRuleDO();
        bean.setId(2L);
        bean.setName("新队员磨合期");
        bean.setGrade("rookie");
        bean.setRequiredMinutesPerWeek(1200);
        bean.setAppliesTo("USERS");
        bean.setPriority(10);
        bean.setStatus(0);
        return bean;
    }

    private static ForayAttendanceRuleEffectPreviewRespVO previewRespVO() {
        return ForayAttendanceRuleEffectPreviewRespVO.builder()
                .weekStartDate(LocalDate.of(2026, 12, 7))
                .rows(List.of(ForayAttendanceRuleEffectPreviewRespVO.Row.builder()
                        .userId(1L).nickname("芋道源码").deptId(103L).deptName("研发部门")
                        .grade("default").matchedBy("ALL")
                        .requiredMinutes(1440).baseRequiredMinutes(1800).leaveWorkdays(1)
                        .workedMinutes(1800).metRequired(true)
                        .build()))
                .summary(ForayAttendanceRuleEffectPreviewRespVO.Summary.builder()
                        .total(12).metAbove1800(3).changedFromCurrent(1)
                        .build())
                .build();
    }


    private static ForayAttendanceRuleTargetDO targetDO(Long ruleId, String type, Long targetId) {
        return ForayAttendanceRuleTargetDO.builder().ruleId(ruleId).targetType(type).targetId(targetId).build();
    }

    private static AdminUserRespDTO adminUser(Long id, String nickname) {
        AdminUserRespDTO user = new AdminUserRespDTO();
        user.setId(id);
        user.setNickname(nickname);
        user.setStatus(0);
        return user;
    }

    private static DeptRespDTO dept(Long id, String name) {
        DeptRespDTO dept = new DeptRespDTO();
        dept.setId(id);
        dept.setName(name);
        return dept;
    }
}