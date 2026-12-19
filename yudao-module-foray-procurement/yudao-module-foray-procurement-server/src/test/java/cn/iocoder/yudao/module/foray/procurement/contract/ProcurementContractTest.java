package cn.iocoder.yudao.module.foray.procurement.contract;

import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceSaveVO;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 契约测试：跨模块接入点的静态约束（前端不可写字段 / BPMN 定义 / SQL 与权限码 / 误建报销）。
 *
 * 这些断言保护的是「审查清单」里最容易回归的几类问题：
 * <ol>
 *     <li>金额篡改：请求 VO 里不能出现客户端可信的 amount / totalAmount / businessStatus / processInstanceId；</li>
 *     <li>BPM 双状态源：流程定义 Key、审批人候选人策略、回调监听；</li>
 *     <li>编号并发唯一：数据库唯一键；</li>
 *     <li>发票越权：不允许公开直链字段下发；</li>
 *     <li>误建报销：全模块不得出现报销相关表 / 接口 / 权限码。</li>
 * </ol>
 */
class ProcurementContractTest {

    private static final Path SERVER_DIR = Path.of("src/main");

    @Test
    void application_save_vo_rejects_server_owned_fields() {
        Set<String> fields = fieldNames(ProcurementApplicationSaveVO.class);
        // 客户端只能给「输入」，状态 / 金额 / 流程实例一律服务端计算
        for (String forbidden : List.of("businessStatus", "totalAmount", "processInstanceId", "status",
                "startUserId", "deptLeaderUserId", "approveResult")) {
            assertFalse(fields.contains(forbidden), "ProcurementApplicationSaveVO 不应暴露可写字段：" + forbidden);
        }
        assertTrue(fields.contains("items"), "必须能提交明细");
        assertTrue(fields.contains("season"));
        assertTrue(fields.contains("category1"));
    }

    @Test
    void item_save_vo_has_no_amount() {
        Set<String> fields = fieldNames(ProcurementItemSaveVO.class);
        assertTrue(fields.contains("quantity"));
        assertTrue(fields.contains("unitPrice"));
        assertFalse(fields.contains("amount"), "明细金额必须由服务端计算，VO 不允许携带 amount");
    }

    @Test
    void invoice_save_vo_has_no_file_url() {
        Set<String> fields = fieldNames(ProcurementInvoiceSaveVO.class);
        assertFalse(fields.contains("fileUrl"), "发票 URL 只能由服务端写入，禁止客户端指定");
        assertFalse(fields.contains("contentType"));
        assertFalse(fields.contains("fileSize"));
    }

    @Test
    void bpmn_definition_matches_process_key_and_has_dept_leader_approval() throws Exception {
        Path bpmn = SERVER_DIR.resolve("resources/bpm/foray_procurement.bpmn20.xml");
        assertTrue(Files.exists(bpmn), "缺少 BPMN 定义：" + bpmn);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document;
        try (InputStream in = Files.newInputStream(bpmn)) {
            document = factory.newDocumentBuilder().parse(in);
        }
        NodeList processes = document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "process");
        assertEquals(1, processes.getLength(), "只允许定义一个流程");
        Element process = (Element) processes.item(0);
        assertEquals(ProcurementProcessConstants.PROCESS_KEY, process.getAttribute("id"));
        assertEquals("true", process.getAttribute("isExecutable"));

        NodeList tasks = document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "userTask");
        assertEquals(1, tasks.getLength(), "采购审批只有一级：部门负责人");
        Element task = (Element) tasks.item(0);
        // 不能写 flowable:assignee：yudao 的 BpmUserTaskActivityBehavior.handleAssignments
        // 完全忽略 XML 上的 assignee，只按 candidateStrategy 计算候选人后再指派。
        // 写一个看似生效的表达式反而会误导后来的人以为这里有用。
        assertEquals("", task.getAttributeNS("http://flowable.org/bpmn", "assignee"),
                "不允许使用 flowable:assignee，候选人必须由 candidateStrategy 决定");
        // 60=EXPRESSION：读取采购网关在发起前解析并校验后写入的服务端可信流程变量 deptLeaderUserId。
        // 不能用 37=START_USER_DEPT_LEADER：它在任务创建时按发起人部门重新解析负责人，不走采购的
        // 上级回退/负责人有效性校验，也可能把发起人本人指派为审批人（自审）；37 正是 L58 无受理人的根因。
        // 也不能用 38=START_USER_DEPT_LEADER_MULTI：它的 validateParam 要求「部门ID|层级」两段。
        assertEquals("60", firstChildText(task, "http://flowable.org/bpmn", "candidateStrategy"),
                "必须使用 EXPRESSION(60)，由采购网关校验后的服务端可信变量决定审批人");
        assertEquals("${deptLeaderUserId}", firstChildText(task, "http://flowable.org/bpmn", "candidateParam"),
                "表达式必须读取采购流程变量 deptLeaderUserId（Long，由网关解析并校验）");
        // 发起与结束节点齐全，且没有任何「自动通过」网关
        assertEquals(1, document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "startEvent")
                .getLength());
        assertEquals(1, document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "endEvent")
                .getLength());
        assertEquals(0, document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "exclusiveGateway")
                .getLength());
    }

    @Test
    void process_constants_are_stable() {
        assertEquals("foray_procurement", ProcurementProcessConstants.PROCESS_KEY);
        Set<String> variables = Set.of(ProcurementProcessConstants.VARIABLE_APPLICATION_NO,
                ProcurementProcessConstants.VARIABLE_TOTAL_AMOUNT,
                ProcurementProcessConstants.VARIABLE_START_USER_ID,
                ProcurementProcessConstants.VARIABLE_DEPT_LEADER_USER_ID);
        assertTrue(variables.contains("deptLeaderUserId"), "审批人变量必须与 BPMN 中的 ${deptLeaderUserId} 同名");
    }

    @Test
    void sql_has_unique_keys_and_no_reimbursement() throws Exception {
        Path sql = Path.of("..", "..", "sql/mysql/foray_procurement.sql").normalize();
        assertTrue(Files.exists(sql), "缺少 SQL：" + sql.toAbsolutePath());
        String content = Files.readString(sql, StandardCharsets.UTF_8).toLowerCase();
        // 唯一键：申请编号、编号流水
        assertTrue(content.contains("uk_application_no"), "缺少 application_no 唯一键");
        assertTrue(content.contains("uk_code_seq_season_abbr"), "缺少编号流水唯一键");
        // process_instance_id 刻意不做唯一键：提交中会用同一个哨兵值占位，
        // 加唯一键会让两张单并发提交时第二张直接撞键报错；防重复提交靠的是
        // updateBusinessStatusIfCurrent 的 process_instance_id IS NULL 条件更新。
        assertFalse(content.contains("uk_process_instance_id"),
                "process_instance_id 不能建唯一键：提交中哨兵值会让并发提交撞键");
        assertTrue(content.contains("idx_application_process_instance"), "缺少 process_instance_id 普通索引");
        // 审计字段与租户字段
        for (String column : List.of("tenant_id", "creator", "create_time", "updater", "update_time", "deleted",
                "total_amount", "business_status", "process_instance_id", "quantity", "unit_price", "file_url")) {
            assertTrue(content.contains("`" + column + "`"), "缺少列：" + column);
        }
        // 不做报销
        assertFalse(content.contains("报销"), "采购模块不得出现报销表 / 菜单");
        assertFalse(content.contains("reimburse_"), "采购模块不得出现报销表");
        assertFalse(content.contains("reimburse"), "采购模块不得出现 reimburse 相关表 / 权限码");
        // 权限码
        for (String permission : List.of("foray:procurement:query", "foray:procurement:create", "foray:procurement:update",
                "foray:procurement:delete", "foray:procurement:submit", "foray:procurement:cancel",
                "foray:procurement:purchase", "foray:procurement:close", "foray:procurement:invoice:create",
                "foray:procurement:invoice:delete")) {
            assertTrue(content.contains(permission), "缺少权限码：" + permission);
        }
        // 可重复执行
        assertTrue(content.contains("create table if not exists"));
        assertTrue(content.contains("delete") && content.contains("between 25700 and 25799"));
    }

    @Test
    void module_sources_never_mention_reimbursement() throws Exception {
        Path javaRoot = SERVER_DIR.resolve("java");
        List<Path> sources;
        try (var stream = Files.walk(javaRoot)) {
            sources = stream.filter(path -> path.toString().endsWith(".java")).collect(Collectors.toList());
        }
        assertFalse(sources.isEmpty());
        for (Path source : sources) {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            String lower = text.toLowerCase();
            assertFalse(lower.contains("reimburs"), "误建报销：" + source);
            assertFalse(lower.contains("expense_report"), "误建报销：" + source);
        }
    }

    @Test
    void auto_configuration_is_registered() throws Exception {
        Path imports = SERVER_DIR.resolve("resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");
        assertTrue(Files.exists(imports), "缺少 AutoConfiguration.imports");
        List<String> lines = Files.readAllLines(imports, StandardCharsets.UTF_8).stream()
                .map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#")).collect(Collectors.toList());
        assertTrue(lines.contains("cn.iocoder.yudao.module.foray.procurement.framework.config.ForayProcurementConfiguration"));
    }

    @Test
    void permission_codes_in_controllers_are_declared_in_sql() throws Exception {
        Path sql = Path.of("..", "..", "sql/mysql/foray_procurement.sql").normalize();
        String sqlContent = Files.readString(sql, StandardCharsets.UTF_8);
        Set<String> permissions = new HashSet<>();
        Path controllerRoot = SERVER_DIR.resolve("java/cn/iocoder/yudao/module/foray/procurement/controller");
        try (var stream = Files.walk(controllerRoot)) {
            for (Path source : stream.filter(p -> p.toString().endsWith("Controller.java")).collect(Collectors.toList())) {
                String text = Files.readString(source, StandardCharsets.UTF_8);
                var matcher = java.util.regex.Pattern.compile("hasPermission\\('(foray:procurement:[a-z:]+)'\\)")
                        .matcher(text);
                while (matcher.find()) {
                    permissions.add(matcher.group(1));
                }
            }
        }
        assertFalse(permissions.isEmpty(), "控制器必须声明 @PreAuthorize 权限码");
        for (String permission : permissions) {
            assertTrue(sqlContent.contains(permission), "SQL 未声明权限码：" + permission);
        }
        // 审批动作不提供「直接改状态」的权限：任何权限码都不允许叫 approve/review
        for (String permission : permissions) {
            assertFalse(permission.contains("approve") || permission.contains("review"),
                    "审批权不得由本模块权限码授予（必须走 BPM 任务）：" + permission);
        }
    }

    // ========== 工具方法 ==========

    private static Set<String> fieldNames(Class<?> clazz) {
        return Arrays.stream(clazz.getDeclaredFields())
                .filter(field -> !java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .collect(Collectors.toSet());
    }

    private static String firstChildText(Element element, String namespace, String localName) {
        NodeList nodes = element.getElementsByTagNameNS(namespace, localName);
        assertNotNull(nodes);
        assertTrue(nodes.getLength() > 0, "缺少扩展元素 " + localName);
        return nodes.item(0).getTextContent().trim();
    }

}