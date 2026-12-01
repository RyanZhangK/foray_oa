package cn.iocoder.yudao.module.foray.procurement.util;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

    private static final List<String> FORBIDDEN_APPROVAL_SUFFIXES = List.of(
            "approve", "audit", "review", "callback", "process", "workflow", "status");

    @Test
    void every_controller_permission_is_declared_in_sql() throws Exception {
        String sql = Files.readString(SQL, StandardCharsets.UTF_8);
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
        assertFalse(used.isEmpty(), "未在 Controller 中发现任何 foray:procurement 权限码");
        for (String permission : used) {
            assertTrue(declared.contains(permission), "权限码未在 SQL 菜单中声明：" + permission);
        }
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