package cn.iocoder.yudao.module.foray.attendance.convert;

import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleTargetRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 档位 DO → VO 转换测试。
 *
 * <p>重点是 {@code targets} 这条链路：以前 {@code GET /list} 走单参 {@code convert}，
 * {@code targets} 永远是空数组、{@code targetName} 永远是 null，管理页看不到「档位挂了谁」，
 * 编辑回填空列表后一保存就把挂靠清空。这里的用例锁住「批量转换 + 名字回填」这条唯一正确路径。
 */
class ForayAttendanceConvertTest {

    @Test
    @DisplayName("单参 convert：targets 是空数组而不是 null（ALL 档约定）")
    void convertSingleArgKeepsEmptyArray() {
        ForayAttendanceRuleRespVO vo = ForayAttendanceConvert.convert(rule(1L, "default"));

        assertNotNull(vo.getTargets());
        assertTrue(vo.getTargets().isEmpty());
        assertEquals("default", vo.getGrade());
    }

    @Test
    @DisplayName("convertTargetList：只映射 type/id，targetName 恒 null（对外输出不要直接用）")
    void convertTargetListLeavesNameNull() {
        List<ForayAttendanceRuleTargetRespVO> list = ForayAttendanceConvert.convertTargetList(List.of(
                target("USER", 12L), target("DEPT", 103L)));

        assertEquals(2, list.size());
        assertEquals("USER", list.get(0).getTargetType());
        assertEquals(12L, list.get(0).getTargetId());
        assertNull(list.get(0).getTargetName());
    }

    @Test
    @DisplayName("fillTargetNames：按类型用批量名字表回填（类型比对是精确的 USER / DEPT）")
    void fillTargetNamesUsesBatchMaps() {
        List<ForayAttendanceRuleTargetRespVO> list = ForayAttendanceConvert.convertTargetList(List.of(
                target("USER", 12L), target("DEPT", 103L)));

        ForayAttendanceConvert.fillTargetNames(list, Map.of(12L, "张三"), Map.of(103L, "研发部门"));

        assertEquals("USER", list.get(0).getTargetType());
        assertEquals("张三", list.get(0).getTargetName());
        assertEquals("DEPT", list.get(1).getTargetType());
        assertEquals("研发部门", list.get(1).getTargetName());
    }

    @Test
    @DisplayName("fillTargetNames：名字表里没有就留 null（失效挂靠由调用方给占位名），不抛异常")
    void fillTargetNamesToleratesMissing() {
        List<ForayAttendanceRuleTargetRespVO> list = ForayAttendanceConvert.convertTargetList(List.of(
                target("USER", 999L)));

        ForayAttendanceConvert.fillTargetNames(list, Map.of(), Map.of());

        assertNull(list.get(0).getTargetName());
    }

    @Test
    @DisplayName("convertRuleList：按 ruleId 分组挂回 targets，没有挂靠的规则给空数组")
    void convertRuleListGroupsTargets() {
        List<ForayAttendanceRuleDO> rules = List.of(rule(1L, "default"), rule(2L, "rookie"));
        List<ForayAttendanceRuleTargetRespVO> rookieTargets = ForayAttendanceConvert.convertTargetList(
                List.of(target("USER", 12L)));
        ForayAttendanceConvert.fillTargetNames(rookieTargets, Map.of(12L, "张三"), Map.of());

        List<ForayAttendanceRuleRespVO> list = ForayAttendanceConvert.convertRuleList(rules,
                Map.of(2L, rookieTargets));

        assertEquals(2, list.size());
        assertTrue(list.get(0).getTargets().isEmpty());
        assertEquals(1, list.get(1).getTargets().size());
        assertEquals("张三", list.get(1).getTargets().get(0).getTargetName());
    }

    @Test
    @DisplayName("convertRuleList：null 输入给空列表，不返回 null")
    void convertRuleListHandlesNull() {
        assertTrue(ForayAttendanceConvert.convertRuleList(null, Map.of()).isEmpty());
        assertEquals(1, ForayAttendanceConvert.convertRuleList(List.of(rule(1L, "default")), null).size());
    }

    private static ForayAttendanceRuleDO rule(Long id, String grade) {
        return ForayAttendanceRuleDO.builder()
                .id(id).name(grade).grade(grade).appliesTo(ForayAttendanceRuleDO.APPLIES_TO_ALL)
                .priority(0).requiredMinutesPerWeek(1800).status(ForayAttendanceRuleDO.STATUS_ENABLE).build();
    }

    private static ForayAttendanceRuleTargetDO target(String type, Long targetId) {
        return ForayAttendanceRuleTargetDO.builder()
                .ruleId(2L).targetType(type).targetId(targetId).build();
    }

}