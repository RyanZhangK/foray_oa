package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 考勤规则「效果预览」Response VO（契约 §2.3）。
 *
 * <p>回答的问题是「按现在的档位，谁会与当初结算的结论不一样」：逐人给出命中档位、折算后的阈值、
 * 本周已出勤，以及<b>已结算快照结论 vs 当前配置现算结论</b>的翻转变动人数。
 *
 * <p>为什么要说清楚这个口径：预览接口在<b>保存之后</b>调用，方法内拿不到「改动前」的配置，
 * 所以这里<b>没有</b>「改前 vs 改后」这个维度。字段名 {@code changedFromCurrent} 保留是为了不破坏
 * 已冻结的前端契约，但它的语义是「vs 已结算快照」，不是「vs 改动前」；
 * 没有结算基准时 {@code baselineAvailable=false}，此时 {@code changedFromCurrent=0} 不代表「没人会变」。
 *
 * <p>{@code weekStartDate} 是归一化后的周一；{@code rows} 与 {@code summary} 均不为 null，
 * 没有人员时 {@code rows} 是空数组。
 */
@Schema(description = "管理后台 - 考勤规则效果预览 Response VO")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceRuleEffectPreviewRespVO {

    @Schema(description = "归一化后的考勤周周一", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-07")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    @Schema(description = "逐人预览结果（不会为 null）", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Row> rows;

    @Schema(description = "汇总（不会为 null）", requiredMode = Schema.RequiredMode.REQUIRED)
    private Summary summary;

    /**
     * 单个人在本周的预览结果。
     */
    @Schema(description = "管理后台 - 考勤规则效果预览行")
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Row {

        @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Long userId;

        @Schema(description = "昵称", example = "芋道源码")
        private String nickname;

        @Schema(description = "部门编号，可为 null", example = "103")
        private Long deptId;

        @Schema(description = "部门名，可为 null", example = "研发部门")
        private String deptName;

        @Schema(description = "命中的档位键", requiredMode = Schema.RequiredMode.REQUIRED, example = "default")
        private String grade;

        @Schema(description = "命中依据：ALL / USER:12 / DEPT:103", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "ALL")
        private String matchedBy;

        @Schema(description = "折算后的实际阈值（分钟）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1440")
        private Integer requiredMinutes;

        @Schema(description = "档位原值（未折算，分钟）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1800")
        private Integer baseRequiredMinutes;

        @Schema(description = "本周落在周一~周五的请假天数", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer leaveWorkdays;

        @Schema(description = "本周已出勤分钟", requiredMode = Schema.RequiredMode.REQUIRED, example = "1800")
        private Integer workedMinutes;

        @Schema(description = "是否达标：workedMinutes >= requiredMinutes", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "true")
        private Boolean metRequired;

        @Schema(description = "【已结算快照结论】该周已结算时，快照里当时记下的 metRequired；该周未结算时为 null。"
                + "注意它<b>不是</b>「改动前的配置」——预览接口在保存之后调用，拿不到改动前的阈值。"
                + "非 null 且与 metRequired 不同，含义是「按现在的档位重算，这个人的结论会与当初结算的不一致」。",
                example = "false")
        private Boolean metRequiredBefore;

        @Schema(description = "本行是否已出错（例如拼装该用户周视图时抛了异常）。为 true 时数值字段不可信，"
                + "前端应显示 error 文本而不是把它当成「0 分钟出勤」。", example = "false")
        private Boolean error;

        @Schema(description = "error=true 时的错误摘要（便于运营反馈问题），正常为 null", example = "拼装周视图失败: ...")
        private String errorMessage;

    }

    /**
     * 汇总。几个数字语义各不相同，前端文案依赖它们，不要互换：
     * <ul>
     *   <li>{@code total} —— 参与预览的人数；</li>
     *   <li>{@code metAbove1800} —— 出勤分钟 &gt;= 1800 的人数（固定参照线，不是「按档位达标的人数」）；</li>
     *   <li>{@code baselineUsers} —— 有对照基准的人数，即该周<b>已结算</b>的人数。为 0 说明本周还没结算，
     *       {@code changedFromCurrent} 按定义必然是 0，不能理解成「没人会变」；</li>
     *   <li>{@code changedFromCurrent} —— <b>已结算快照的结论</b>与<b>按当前档位现算的结论</b>不一致的人数。
     *       它回答的是「按现在的配置，有多少人的结论会与当初结算的不一样」，
     *       <b>不是</b>「改动前的配置 vs 改动后的配置」——预览接口在保存之后调用，拿不到改动前的阈值。
     *       只统计 {@code baselineUsers} 里结论翻转的人；</li>
     *   <li>{@code errorUsers} —— 行级出错的人数，{@code failedUsers} 是他们的编号。</li>
     * </ul>
     */
    @Schema(description = "管理后台 - 考勤规则效果预览汇总")
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Summary {

        @Schema(description = "参与预览的人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
        private Integer total;

        @Schema(description = "出勤分钟 >= 1800 的人数（固定参照线）", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
        private Integer metAbove1800;

        @Schema(description = "已结算快照结论与当前配置现算结论不一致的人数（只统计已结算的人）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer changedFromCurrent;

        @Schema(description = "是否至少有一个人的结论有对照基准（即本周至少有 1 人已结算）。"
                + "false 时 changedFromCurrent 恒为 0 且不代表「没人会变」，前端必须单独提示「本周未结算，暂无对照基准」。",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        private Boolean baselineAvailable;

        @Schema(description = "有对照基准的人数（本周已结算人数），=0 即 baselineAvailable=false",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
        private Integer baselineUsers;

        @Schema(description = "行级出错的人数（这些人的数值不可信，已在 rows 里标 error）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
        private Integer errorUsers;

        @Schema(description = "行级出错的用户编号，便于前端「只看失败的人」", example = "[12]")
        private List<Long> failedUsers;

        /**
         * 兼容既有调用方的三参构造（{@code new Summary(total, metAbove1800, changedFromCurrent)}）。
         *
         * <p>两个辅助字段按「没有基准 / 没有出错」兜底：老调用点本来就没有这个信息，
         * 用全参构造重写只会让调用点变成一串难读的字面量。
         */
        public Summary(Integer total, Integer metAbove1800, Integer changedFromCurrent) {
            this(total, metAbove1800, changedFromCurrent, Boolean.FALSE,
                    changedFromCurrent == null ? 0 : changedFromCurrent, 0, new ArrayList<>());
        }

    }

}