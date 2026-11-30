package cn.foray.oa.server.service.migration;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 迁移问题类型（{@code foray_migration_issue.kind}）。
 *
 * <p>口径来源：docs/stage0-id-mapping.md §3（人员人工确认清单）、§5（校验八项）、
 * docs/stage0-field-mapping.md §0.1（{@code _invalid} 记录落 {@code data_issue}）。
 *
 * <p>为什么要把类型分这么细：迁移收口的判据是「未解决条数为 0」（plan.md 阶段 4 出口条件），
 * 但不同类型的人工处理方式完全不同——人员待确认要去花名册里找人，关联失效要决定挂哪个项目，
 * 金额不符要翻发票。分不清类型就等于把一堆异构问题丢给一个人肉排查。
 */
@Getter
@AllArgsConstructor
public enum ForayMigrationIssueKind {

    /**
     * 人员匹配不上：双键（open_id / 唯一姓名）都没命中，或重名无法自动判定。
     * 处理三选一：绑定已有账号 / 新建停用账号 / 标记 dropped。
     */
    USER_UNMATCHED("user_unmatched", "人员待确认"),

    /**
     * 关联失效：旧记录指向的项目/里程碑在迁移后找不到，或指向了未迁移的行。
     * 处理：人工指定目标，或接受置空。
     */
    INVALID_LINK("invalid_link", "关联失效"),

    /**
     * 未知枚举：旧值不在字典里也没有兼容别名。
     * 处理：补别名或人工归一。
     */
    UNKNOWN_ENUM("unknown_enum", "未知枚举"),

    /**
     * 源数据漂移：再次导入时 checksum 与已登记的不一致。
     * 处理：确认以哪一版为准。
     */
    CHECKSUM_DRIFT("checksum_drift", "源数据漂移"),

    /**
     * 行数不守恒：成功数 + 丢弃数 ≠ 源记录数。这条一定是 bug，不是数据问题。
     */
    ROW_COUNT_MISMATCH("row_count_mismatch", "行数不守恒"),

    /**
     * 金额不符：{@code unit_price × quantity} 与旧表里记的总价对不上。
     * 处理：人工确认以哪一个为准（新库以服务端重算为准，这类多为旧表手改过）。
     */
    AMOUNT_MISMATCH("amount_mismatch", "金额不符"),

    /**
     * 旧系统自己就标记为非法（{@code _invalid}）的记录。记录不丢弃，落库后人工补齐。
     */
    DATA_ISSUE("data_issue", "旧数据已标记非法"),

    /**
     * 人工确认后不迁移。只标记，不物理删除，便于事后追溯。
     */
    DROPPED("dropped", "人工确认不迁移"),

    /**
     * 其他需要留痕的问题（例如未知组别落默认组）。细节写在 {@code detail}。
     */
    OTHER("other", "其他问题");

    private final String code;

    private final String label;

    public static ForayMigrationIssueKind of(String code) {
        if (code == null) {
            return null;
        }
        String trimmed = code.trim();
        return Arrays.stream(values())
                .filter(item -> item.code.equalsIgnoreCase(trimmed))
                .findFirst()
                .orElse(null);
    }

}