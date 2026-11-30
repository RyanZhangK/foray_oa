package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationReportRespVO;
import cn.foray.oa.server.controller.admin.migration.vo.ForayReleaseGateRespVO;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 上线准入检查实现：把 {@code plan.md} 阶段 5 的门槛翻译成几条可数的检查项。
 *
 * <h2>为什么要有这个接口</h2>
 * plan.md 的出口条件是「无人回旧门户」，但**能不能开始切流**的前提是另一句：
 * 「差异清单为空或逐条签认才允许切流」。这句话如果没有可执行的东西去核对，
 * 就只能靠人记得——而人一定会在赶进度的时候忘记。
 * 这个接口把「还差几条」变成数字，让「可以上了」这句话有据可查。
 *
 * <h2>哪些是阻断项，哪些只是提醒</h2>
 * 阻断项必须是**在账本里能数出来的**：
 * 未签认条目、迁移批次没收口、表级行数不守恒、一条迁移都没跑过。
 * 「回滚演练做没做」这种账本里没有的事实，只能作为提示项——
 * 谎报一个「已演练」比不检查更危险，所以宁可承认查不到。
 *
 * <h2>不做「一键放行」</h2>
 * 放行的唯一方式是去把剩下的条目签认掉。提供一个把红色变绿色的按钮，
 * 等于把这个门槛作废。
 */
@Slf4j
@Service
public class ForayReleaseGateServiceImpl implements ForayReleaseGateService {

    /**
     * 阶段编号，用于日志与提示文案对齐 plan.md 的章节。
     */
    private static final String STAGE = "阶段 5";

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    @Resource
    private ForayMigrationReportService reportService;

    @Override
    public ForayReleaseGateRespVO getGate() {
        ForayMigrationReportRespVO report = reportService.getLatestReport();
        List<ForayReleaseGateRespVO.Gate> gates = new ArrayList<>();

        // 1. 前提：确实跑过迁移。没跑过时后面几项都会是 0，看上去「全绿」，必须单独拦一道。
        boolean ran = report.getBatchNo() != null && !report.getBatchNo().isEmpty();
        gates.add(gate("migration_ran", "至少跑过一次迁移",
                ran ? 1L : 0L, "= 1", ran, true,
                "还没跑过迁移：先按 docs/stage4-migration-and-overview.md §3 跑一次（建议先 --dry-run）"));

        // 2. 核心门槛：人工确认条目清零（plan.md 第 7 节第 1 条）。
        long unresolved = issueMapper.countUnresolved();
        gates.add(gate("unresolved_issues", "迁移人工确认条目已清零",
                unresolved, "= 0", unresolved == 0, true,
                "还有 " + unresolved + " 条未签认：用 PUT /foray/migration/issue/resolve 逐条处理，"
                        + "明细见 GET /foray/migration/issue/list"));

        // 3. 最近批次不能有失败行。
        // 注意：这里只判「行失败」，不复用 report.settled ——
        // settled 的定义是 failedTotal == 0 && unresolved == 0，把两件事并成了一个布尔。
        // 直接用它会让「还有 5 条未签认」在「批次收口」这一项上再报一次，
        // 提示还指向「重跑批次」，把运维往错方向推（实测踩到过）。
        long failedRows = report.getFailedRows() == null ? 0L : report.getFailedRows();
        gates.add(gate("batch_rows", "最近批次没有失败行",
                failedRows, "= 0", failedRows == 0, true,
                "最近批次 " + report.getBatchNo() + " 有 " + failedRows
                        + " 行迁移失败：修掉原因后重跑同一批次，重跑是幂等的"));

        // 4. 表级行数守恒：每张表的 beforeRows → afterRows 不能凭空少。
        List<String> broken = new ArrayList<>();
        if (report.getTables() != null) {
            for (ForayMigrationReportRespVO.TableReport table : report.getTables()) {
                if (Boolean.FALSE.equals(table.getConserved())) {
                    broken.add(table.getLegacyTable() + "(" + table.getBeforeRows() + "→" + table.getAfterRows() + ")");
                }
            }
        }
        gates.add(gate("row_conservation", "目标表行数不减少",
                (long) broken.size(), "= 0", broken.isEmpty(), true,
                "这些表在迁移后行数变少了：" + String.join("、", broken)
                        + "；先查是不是被重复导入的回滚逻辑误删"));

        // 5. 提示项：回滚演练。账本里没有这个事实，如实标注查不到。
        gates.add(gate("rollback_rehearsed", "回滚演练已做（账本无法核对，需人工确认）",
                0L, "人工确认", true, false,
                "docs/stage0-id-mapping.md §6 的 L1 单批回滚未在预发库跑过："
                        + "上线前请人工演练一次并按 DELETE ... WHERE batch_no=? 核对"));

        long blocking = gates.stream()
                .filter(g -> Boolean.TRUE.equals(g.getBlocking()) && !Boolean.TRUE.equals(g.getPassed()))
                .count();

        ForayReleaseGateRespVO resp = new ForayReleaseGateRespVO();
        resp.setGates(gates);
        resp.setBlockingCount((int) blocking);
        resp.setReady(blocking == 0);
        resp.setSampledAt(System.currentTimeMillis());
        log.info("[getGate][{} 准入检查：blocking={} ready={}]", STAGE, blocking, resp.getReady());
        return resp;
    }

    /**
     * 造一条检查结果。
     *
     * @param key      检查项标识
     * @param label    检查项名称
     * @param value    当前数值
     * @param expected 阈值说明
     * @param passed   是否通过
     * @param blocking 是否阻断切流
     * @param hint     不通过时的下一步（通过时会被清空）
     * @return 检查项
     */
    private static ForayReleaseGateRespVO.Gate gate(String key, String label, Long value, String expected,
                                                    boolean passed, boolean blocking, String hint) {
        ForayReleaseGateRespVO.Gate g = new ForayReleaseGateRespVO.Gate();
        g.setKey(key);
        g.setLabel(label);
        g.setValue(value);
        g.setExpected(expected);
        g.setPassed(passed);
        g.setBlocking(blocking);
        // 通过时不留 hint：一条「已通过」的项旁边挂着操作建议会让人以为还没做完
        g.setHint(passed ? null : hint);
        return g;
    }

}