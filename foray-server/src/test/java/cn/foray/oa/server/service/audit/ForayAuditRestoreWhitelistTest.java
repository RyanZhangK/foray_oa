package cn.foray.oa.server.service.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 审计「可恢复动作」白名单的冻结测试。
 *
 * <p>恢复 = 用历史快照覆盖当前值，这是系统里唯一能改写已完成业务数据的入口。
 * 白名单是它唯一的安全边界：一旦有人为了让某个动作「也能撤销」而往集合里加一项，
 * 就等于新开了一条绕过业务规则写数据的路（例如直接恢复一条已审批的采购单）。
 *
 * <p>所以这里断言的是<b>集合的精确内容</b>，不是「包含某几个」——多一项也必须让测试失败。
 */
class ForayAuditRestoreWhitelistTest {

    @Test
    @DisplayName("可恢复动作恰好是这三个")
    void restorableActions_exactSet() {
        assertEquals(Set.of("procurement.leader_approval", "task.exec_status", "preference.update"),
                ForayAuditServiceImpl.restorableActions());
    }

    @Test
    @DisplayName("非白名单动作不可恢复（含其派生动作，防止 restore 套娃）")
    void restorableActions_rejectsOthers() {
        Set<String> actions = ForayAuditServiceImpl.restorableActions();

        assertFalse(actions.contains("notice.publish"));
        assertFalse(actions.contains("role.grant"));
        // 恢复本身也写一条审计日志（xxx.restore）：如果它自己可恢复，
        // 就出现了「恢复一条恢复记录」的递归入口。
        assertFalse(actions.contains("preference.update.restore"));
        assertFalse(actions.contains("procurement.leader_approval.restore"));
    }

    @Test
    @DisplayName("白名单不可被外部修改")
    void restorableActions_unmodifiable() {
        Set<String> actions = ForayAuditServiceImpl.restorableActions();

        assertThrows(UnsupportedOperationException.class, () -> actions.add("notice.publish"));
        assertTrue(actions.contains("task.exec_status"));
    }

}