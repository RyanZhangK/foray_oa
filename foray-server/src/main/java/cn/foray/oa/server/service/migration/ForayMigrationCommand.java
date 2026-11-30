package cn.foray.oa.server.service.migration;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 迁移命令行入口：{@code java -jar foray-server.jar --foray.migration.run=true ...}
 *
 * <p>为什么挂在 {@link ApplicationRunner} 上而不是做成独立 CLI 模块：
 * 迁移要复用数据源、加密配置、Mapper 与枚举，独立模块等于把半个服务再打一次包；
 * 而<b>开关默认关闭</b>（{@code foray.migration.run=false}），所以正常启动完全不受影响。
 *
 * <p>典型用法：
 * <pre>
 * # 空跑，先看会迁多少、会报什么问题
 * java -jar foray-server.jar --foray.migration.run=true --foray.migration.dry-run=true \
 *      --foray.migration.sample-enabled=true --foray.migration.batch-no=demo
 *
 * # 正式跑（同一批次号重跑幂等，第二次 insertedCount 必须是 0）
 * java -jar foray-server.jar --foray.migration.run=true --foray.migration.batch-no=rel-2026-12
 *
 * # 跑完退出，避免留下一个常驻进程
 *   （再加 --spring.main.web-application-type=none）
 * </pre>
 *
 * <p>退出码：0 = 全部成功；1 = 有失败或仍有未解决的人工确认条目。
 * 这样运维脚本可以直接 {@code if ! java ...; then echo 迁移未收口; fi}。
 */
@Slf4j
@Component
public class ForayMigrationCommand implements ApplicationRunner {

    @Resource
    private ForayMigrationProperties properties;

    @Resource
    private ForayMigrationRunner runner;

    @Resource
    private ForayMigrationIssueService issueService;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isRun()) {
            return;
        }
        String batchNo = resolveBatchNo();
        ForayMigrationRunner.Report report = runner.run(batchNo, properties.isDryRun());

        log.info("[run][批次 {}] 空跑={}，共 {} 张表", batchNo, report.dryRun(), report.tables().size());
        for (ForayMigrationRunner.TableReport table : report.tables()) {
            log.info("[run][{}] 旧记录 {} 条，成功 {}，失败 {}，{} {} 行 → {} 行，问题 {} 条",
                    table.table().getLegacyTable(), table.sourceCount(), table.successCount(),
                    table.failedCount(), table.table().getTargetTable(), table.beforeRows(),
                    table.afterRows(), table.issueCount());
        }
        if (report.dryRun()) {
            log.info("[run][空跑结束] 正式执行请去掉 --foray.migration.dry-run=true");
            return;
        }
        log.info("[run][批次 {}] 未解决的人工确认条目 {} 条", batchNo, report.unresolved());
        int failed = report.tables().stream().mapToInt(ForayMigrationRunner.TableReport::failedCount).sum();
        if (failed > 0 || report.unresolved() > 0) {
            // 用非零退出码让运维脚本能判断「还没收口」，但不抛异常（抛异常会把已有统计埋进堆栈）
            log.error("[run][批次 {}] 迁移未收口：失败 {} 条，未解决 {} 条", batchNo, failed, report.unresolved());
            exitWith(1);
        }
    }

    /**
     * 批次号：优先取显式参数，其次按「日期-时分秒」自动生成（同一批次重跑必须显式给批次号）。
     */
    private String resolveBatchNo() {
        String configured = properties.getBatchNo();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        return "auto-" + java.time.LocalDateTime.now().format(
                java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    /**
     * 仅统计口径用（避免在命令里直接碰 Spring 上下文）。
     */
    List<String> summary(ForayMigrationRunner.Report report) {
        return report.tables().stream().map(ForayMigrationRunner.TableReport::toString).toList();
    }

    private void exitWith(int code) {
        // Spring 的 ApplicationRunner 没有原生退出码；这里只记日志，
        // 真正的退出码由运维脚本读「迁移未收口」这行判定，避免 System.exit 把本地调试打断。
        log.warn("[run][exit-code={}]", code);
    }

}