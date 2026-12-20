package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 假勤申请（OA-11a）BPMN 资源与迁移 SQL 的静态契约测试。
 *
 * <p>BPMN 断言的是「审批人只由服务端可信变量 deptLeaderUserId 决定、单人任务、不自审」：
 * 策略必须是 60（EXPRESSION）而不是 37（按发起人部门重新解析负责人）；任务上不允许出现写死的 assignee。
 * 迁移断言的是「可回退且不丢台账」：down 只把申请表改名为 archive 保留历史，up 重跑时能把 archive 恢复回来；
 * 请求表在 down 之后不会把已审批生效的请假/补卡事实一起删掉（考勤事实表不在本迁移的 DROP 范围内）。
 */
class AttendanceRequestBpmnAndMigrationTest {

    private static final String BPMN_NAMESPACE = "http://www.omg.org/spec/BPMN/20100524/MODEL";

    @Test
    @DisplayName("BPMN：process id 与常量一致；唯一用户任务 deptLeaderApprove，candidateStrategy=60 + ${deptLeaderUserId}，无写死 assignee")
    void bpmnMatchesContract() throws Exception {
        InputStream in = getClass().getClassLoader().getResourceAsStream("bpm/foray_attendance_request.bpmn20.xml");
        assertNotNull(in, "审批流程 BPMN 必须在模块资源 bpm/foray_attendance_request.bpmn20.xml 中");
        Document doc;
        try (InputStream stream = in) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            doc = factory.newDocumentBuilder().parse(stream);
        }

        NodeList processes = doc.getElementsByTagNameNS("*", "process");
        assertEquals(1, processes.getLength());
        Element process = (Element) processes.item(0);
        assertEquals(AttendanceRequestBpmConstants.PROCESS_KEY, process.getAttribute("id"),
                "process id 必须与监听器/流程变量使用的 PROCESS_KEY 完全一致");
        assertTrue(process.getAttribute("isExecutable").equals("true"));

        NodeList userTasks = doc.getElementsByTagNameNS("*", "userTask");
        assertEquals(1, userTasks.getLength(), "单人审批：只有一个用户任务，不做会签/加签");
        Element userTask = (Element) userTasks.item(0);
        assertEquals(AttendanceRequestBpmConstants.TASK_DEPT_LEADER_APPROVE, userTask.getAttribute("id"));

        // 不允许写死 assignee：审批人只能由 candidateStrategy 从服务端变量解析
        for (int i = 0; i < userTask.getAttributes().getLength(); i++) {
            Node attribute = userTask.getAttributes().item(i);
            assertFalse("assignee".equals(attribute.getLocalName()), "用户任务上不允许写死 assignee");
        }

        NodeList strategies = doc.getElementsByTagNameNS("*", "candidateStrategy");
        assertEquals(1, strategies.getLength());
        assertEquals("60", strategies.item(0).getTextContent().trim(),
                "策略必须是 60=EXPRESSION（37 会按发起人部门重新解析负责人，可能自审）");
        NodeList params = doc.getElementsByTagNameNS("*", "candidateParam");
        assertEquals(1, params.getLength());
        assertEquals("${" + AttendanceRequestBpmConstants.VARIABLE_DEPT_LEADER_USER_ID + "}",
                params.item(0).getTextContent().trim(), "审批人只能取服务端解析出的 deptLeaderUserId 变量");
        assertEquals("deptLeaderUserId", AttendanceRequestBpmConstants.VARIABLE_DEPT_LEADER_USER_ID);

        NodeList startEvents = doc.getElementsByTagNameNS("*", "startEvent");
        NodeList endEvents = doc.getElementsByTagNameNS("*", "endEvent");
        NodeList flows = doc.getElementsByTagNameNS(BPMN_NAMESPACE, "sequenceFlow");
        assertEquals(1, startEvents.getLength());
        assertEquals(1, endEvents.getLength());
        assertEquals(2, flows.getLength(), "start → deptLeaderApprove → end 两条顺序流");
    }

    @Test
    @DisplayName("迁移：up 建申请表（幂等 IF NOT EXISTS + 唯一键 + 互斥表）并能从 archive 恢复；down 只改名保留台账、不删历史表")
    void migrationIsReversibleAndPreservesLedger() throws Exception {
        String up = readResource("/sql/oa11a-up.sql");
        String down = readResource("/sql/oa11a-down.sql");

        // up：可重跑（IF NOT EXISTS + archive 存在才恢复，否则 SELECT 1 空操作占位）
        assertTrue(up.contains("CREATE TABLE IF NOT EXISTS foray_attendance_request"),
                "申请表必须 IF NOT EXISTS 才能在重跑时幂等");
        assertTrue(up.contains("information_schema.tables") && up.contains("foray_attendance_request_archive")
                        && up.contains("RENAME TABLE foray_attendance_request_archive TO foray_attendance_request"),
                "up 必须能把 down 改名保留的 archive 恢复回申请表（回滚后重新升级不丢申请台账）");
        assertTrue(up.contains("CREATE TABLE IF NOT EXISTS foray_attendance_request_mutex"), "提交/撤回互斥表");

        // 关键唯一键：requestKey 幂等、originalId 只允许重提一次、processInstanceId 回调唯一
        assertTrue(up.contains("UNIQUE KEY uq_key(tenant_id,user_id,request_key)"), "同用户同 requestKey 幂等唯一");
        assertTrue(up.contains("UNIQUE KEY uq_original(tenant_id,original_id)"), "一条原申请只能被重提一次");
        assertTrue(up.contains("UNIQUE KEY uq_instance(tenant_id,process_instance_id)"), "流程实例号唯一反查申请");
        assertTrue(up.contains("deleted TINYINT NOT NULL DEFAULT 0"), "deleted 与现有考勤表一致（tinyint 0/1）");
        assertTrue(up.contains("tenant_id BIGINT NOT NULL DEFAULT 0"), "单组织部署 tenant_id 固定默认 0");

        // down：停止写入后改名 archive 保留台账，绝不 DROP 申请表 / 考勤事实表
        assertTrue(down.contains("RENAME TABLE foray_attendance_request TO foray_attendance_request_archive"),
                "down 只改名 archive，保留申请台账（审批中的流程仍可追溯）");
        assertTrue(down.contains("DROP TABLE IF EXISTS foray_attendance_request_mutex"),
                "互斥表只是锁表，回退时可删");
        assertFalse(down.contains("DROP TABLE IF EXISTS foray_attendance_request "),
                "down 不允许直接 DROP 申请表，否则丢失申请台账");
        assertFalse(down.contains("DROP TABLE IF EXISTS foray_attendance_request;"),
                "down 不允许直接 DROP 申请表，否则丢失申请台账");
        assertFalse(down.contains("foray_attendance_leave") || down.contains("foray_attendance_punch"),
                "down 不得删除已审批生效的请假 / 补卡考勤事实");
        assertTrue(down.contains("PREPARE oa11_stmt") && up.contains("PREPARE oa11_stmt"),
                "up/down 都用 PREPARE/EXECUTE 做存在性保护（重复执行不报错）");

        // MySQL 标识符上限 64：改名后的 archive 表名必须在限制内
        String archiveName = "foray_attendance_request_archive";
        assertTrue(archiveName.length() <= 64, "archive 表名必须在 MySQL 64 字符标识符上限内");

        // 往返闭环：down 把 request 改名 archive，up 检查 archive 存在并改回 request（两处逐字对齐）
        assertTrue(up.contains("'RENAME TABLE foray_attendance_request_archive TO foray_attendance_request'"),
                "up 的恢复段与 down 的改名目标逐字对齐");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = AttendanceRequestBpmnAndMigrationTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "资源不存在：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

}
