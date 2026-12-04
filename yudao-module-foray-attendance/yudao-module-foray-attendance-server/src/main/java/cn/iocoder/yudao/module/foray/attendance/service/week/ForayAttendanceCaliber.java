package cn.iocoder.yudao.module.foray.attendance.service.week;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 达标判定口径（对应 {@code foray_attendance_weekly_summary.caliber}）。
 *
 * <p>规格 {@code docs/dev/threshold-grades-spec.md} §2 要求周视图带一个「口径版本标识」：
 * 达标判定从「严格大于（{@code >}）」改成「大于等于（{@code >=}）」是<strong>不回填历史快照</strong>的，
 * 所以上周按旧口径结出来的「未达标」今天照样是「未达标」。用户看到一个差 1 分钟的数字会怀疑数据错，
 * 前端要靠这个标识加一句「该周按旧口径判定」——不给标识，任何解释都缺前提。
 *
 * <p><b>判定依据是「这一行是什么时候结出来的」，不是「现在是什么口径」</b>：口径属于结论的一部分，
 * 和阈值、档位一样落进快照，事后改代码不会篡改历史。取不到口径的行（加列之前的旧行）为
 * {@code null}，读侧如实返回「未记录」，不猜成任何一个值。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendanceCaliber {

    LEGACY_GT("gt", "严格大于（已废弃）"),
    GTE("gte", "大于等于");

    /**
     * 口径标识（落库值 / 响应值）
     */
    private final String code;
    /**
     * 给人看的文案
     */
    private final String desc;

    /**
     * 当前口径：本版本起的所有结算都用它。
     */
    public static final ForayAttendanceCaliber CURRENT = GTE;

    /**
     * 落库值：当前口径的标识（{@code 'gte'}）。
     */
    public static String currentCode() {
        return CURRENT.code;
    }

    /**
     * 标识 → 给人看的文案；{@code null} 或未知标识返回 {@code null}（「未记录」，不猜）。
     */
    public static String descOf(String code) {
        if (code == null) {
            return null;
        }
        for (ForayAttendanceCaliber caliber : values()) {
            if (caliber.code.equals(code)) {
                return caliber.desc;
            }
        }
        return null;
    }

}