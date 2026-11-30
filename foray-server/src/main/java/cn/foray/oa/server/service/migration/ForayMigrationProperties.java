package cn.foray.oa.server.service.migration;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 迁移配置（{@code foray.migration.*}）。
 *
 * <p>配置只描述「从哪读」。写哪张表、怎么换算全部写死在代码里——
 * 迁移是一次性动作，如果把字段映射也做成可配置，出问题时面对的是
 * 「配置 + 代码 + 旧导出」三个变量，谁也说不清数据是怎么变成现在这样的。
 *
 * <p>三种数据源按以下优先级取用：
 * <ol>
 *   <li>{@link #sourcePath} 非空：从本地文件读（飞书导出的 JSON 落盘，最常用的真实路径）；</li>
 *   <li>{@link #sampleEnabled} 为 true：用 {@link LegacySampleSource} 生成的构造样本；</li>
 *   <li>两者都没有：{@link #dryRun} 必须为 true，否则直接拒绝执行——空跑一次迁移比写脏数据强。</li>
 * </ol>
 */
@Data
@Component
@ConfigurationProperties(prefix = "foray.migration")
public class ForayMigrationProperties {

    /**
     * 旧导出的 JSON 目录。每个文件是 {@code <语义键>.json}，内容为
     * <pre>{"records":[{"record_id":"recaaa","fields":{"名称":[{"text":"…","type":"text"}]}}]}</pre>
     * 或直接是 {@code [{"record_id":…,"fields":{…}}]} 数组。
     */
    private String sourcePath;

    /**
     * 是否用构造样本代替真实导出。默认关闭：生产环境绝不能因为漏配而把样本灌进库。
     */
    private boolean sampleEnabled = false;

    /**
     * 空跑模式：完整跑一遍迁移逻辑与校验，但不提交事务。
     *
     * <p>没有数据源时它也是唯一允许的运行方式：用样本生成器把链路走通、把校验跑出来，
     * 让人先看到「这批数据会出多少问题」，再把真实导出挂上去。
     */
    private boolean dryRun = false;

    /**
     * 批次号。为空时由运行器按 {@code mig-yyyyMMddHHmmss} 生成。
     */
    private String batchNo;

    /**
     * 语义键 → 真实飞书表名/表 id 的覆盖，例如 {@code tasks: tblxxxx}。
     *
     * <p>为什么需要它：{@code foray_legacy_id_map.legacy_table} 存的是语义键（tasks），
     * 而真实导出的文件名是每赛季一换的 table id。映射关系放在配置里，
     * 迁移报告里再反查回语义键，两边的口径就都保住了。
     */
    private Map<String, String> tableAlias = new LinkedHashMap<>();

    /**
     * 单批最多处理多少条旧记录，0 表示不限。真实数据量上万时用它分批跑，避免单事务过大。
     */
    private int batchSize = 0;

    /**
     * 是否在迁移结束后跑校验（§5 的八项）。只有真实跑通全链路时才需要关掉它做单表重跑。
     */
    private boolean verifyAfterRun = true;

    /**
     * 是否在应用启动后立即执行迁移。
     *
     * <p>默认关闭：迁移是一次性动作，绝不能因为部署一次就自动重跑一遍。
     * 打开它的唯一方式是命令行显式传入 {@code --foray.migration.run=true}
     * （或设置环境变量 {@code FORAY_MIGRATION_RUN=true}），见 {@link ForayMigrationCommand}。
     */
    private boolean run = false;

}