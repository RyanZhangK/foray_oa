package cn.iocoder.yudao.module.foray.procurement.util;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限矩阵契约：Controller 上出现的每个权限码都必须已在 SQL 菜单中登记，
 * 并且审批动作绝不能通过本模块的权限码完成（审批权只在 BPM 候选人策略里）。
 */
class ProcurementPermissionMatrixTest {

    private static final Path SERVER_DIR = Path.of("").toAbsolutePath().normalize();
    private static final Path SQL = SERVER_DIR.resolve("../../sql/mysql/foray_procurement.sql").normalize();
    /** 资金 SQL 在旧 SQL 之后执行：删除旧 25708 并新增 25730–25753 权限 */
    private static final Path FINANCE_SQL = SERVER_DIR.resolve("../../sql/mysql/foray_procurement_finance.sql").normalize();
    /** 旧入口 application/purchase（25708）由资金 SQL 删除，不再属于有效权限集 */
    private static final Set<String> RETIRED_PERMISSIONS = Set.of("foray:procurement:purchase");
    /** 角色/范围标识：不拦截接口，但属于有效授权（如 25732 归还查询） */
    private static final Set<String> SCOPE_MARKERS = Set.of(
            "foray:procurement:repayment:query",
            "foray:procurement:repayment:confirm",
            "foray:procurement:repayment:object",
            "foray:procurement:repayment:withdraw");

    private static final List<String> FORBIDDEN_APPROVAL_SUFFIXES = List.of(
            "approve", "audit", "review", "callback", "process", "workflow", "status");

    @Test
    void every_controller_permission_is_declared_in_sql() throws Exception {
        String sql = Files.readString(SQL, StandardCharsets.UTF_8)
                + "\n" + Files.readString(FINANCE_SQL, StandardCharsets.UTF_8);
        Set<String> declared = new TreeSet<>();
        Matcher matcher = Pattern.compile("foray:procurement:[a-z:]+").matcher(sql);
        while (matcher.find()) {
            declared.add(matcher.group());
        }
        Set<String> used = new TreeSet<>();
        try (var stream = Files.walk(SERVER_DIR.resolve("src/main/java"))) {
            for (Path path : (Iterable<Path>) stream.filter(p -> p.toString().endsWith("Controller.java"))::iterator) {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                Matcher m = Pattern.compile("hasPermission\\('(foray:procurement:[a-z:]+)'\\)").matcher(text);
                while (m.find()) {
                    used.add(m.group(1));
                }
            }
        }
        // 资金权限通过 FundConstants.PERM_* 常量在 service 内校验：被引用即视为使用
        String constants = Files.readString(SERVER_DIR.resolve(
                "src/main/java/cn/iocoder/yudao/module/foray/procurement/enums/FundConstants.java"), StandardCharsets.UTF_8);
        Map<String, String> permByField = new TreeMap<>();
        Matcher cm = Pattern.compile("String (PERM_[A-Z_]+) = .(foray:procurement:[a-z:]+).").matcher(constants);
        while (cm.find()) permByField.put(cm.group(1), cm.group(2));
        StringBuilder allJava = new StringBuilder();
        try (var stream = Files.walk(SERVER_DIR.resolve("src/main/java"))) {
            for (Path path : (Iterable<Path>) stream.filter(p -> p.toString().endsWith(".java")
                    && !p.getFileName().toString().equals("FundConstants.java"))::iterator) {
                allJava.append(Files.readString(path, StandardCharsets.UTF_8));
            }
        }
        String javaText = allJava.toString();
        for (Map.Entry<String, String> e : permByField.entrySet()) {
            if (javaText.contains(e.getKey())) used.add(e.getValue());
        }
        used.addAll(SCOPE_MARKERS);
        assertFalse(used.isEmpty(), "未在 Controller 中发现任何 foray:procurement 权限码");
        for (String permission : used) {
            assertTrue(declared.contains(permission), "权限码未在 SQL 菜单中声明：" + permission);
        }
        declared.removeAll(RETIRED_PERMISSIONS);
        // 反向：SQL 里声明的权限码也必须被某个接口使用，避免出现「空授权」
        for (String permission : declared) {
            assertTrue(used.contains(permission), "SQL 声明了无人使用的权限码：" + permission);
        }
    }

    @Test
    void module_exposes_no_approval_permission() throws Exception {
        try (var stream = Files.walk(SERVER_DIR.resolve("src/main/java"))) {
            for (Path path : (Iterable<Path>) stream.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                Matcher m = Pattern.compile("foray:procurement:([a-z:]+)").matcher(text);
                while (m.find()) {
                    String action = m.group(1);
                    for (String forbidden : FORBIDDEN_APPROVAL_SUFFIXES) {
                        assertFalse(action.endsWith(":" + forbidden) || action.equals(forbidden),
                                "采购模块不得提供审批类权限码：" + action + "（文件 " + path + "）");
                    }
                }
            }
        }
    }

    @Test
    void bpmn_process_id_matches_process_constant() throws Exception {
        String xml;
        try (InputStream in = Files.newInputStream(
                SERVER_DIR.resolve("src/main/resources/bpm/foray_procurement.bpmn20.xml"))) {
            xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(xml.contains("id=\"" + cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants.PROCESS_KEY + "\""),
                "BPMN 的 process id 必须等于 ProcurementProcessConstants.PROCESS_KEY，否则回调监听器将永远收不到事件");
    }

}