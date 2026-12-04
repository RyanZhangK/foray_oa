package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/**
 * 考勤规则「效果预览」Response VO（契约 §2.3）。
 *
 * <p>回答的问题是「改阈值之前，这一改谁会从不达标变达标」：逐人给出命中档位、折算后的阈值、
 * 本周已出勤，以及相对<b>当前生效配置</b>结论的翻转变动人数。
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

        @Schema(description = "按当前已落库配置算出的达标结论。与 metRequired 不同即「这一改会翻转的人」；"
                + "两者相同说明改动尚未生效（预览读到的就是库里现有配置）。", example = "false")
        private Boolean metRequiredBefore;

    }

    /**
     * 汇总。三个数字语义各不相同，前端文案依赖它们，不要互换：
     * <ul>
     *   <li>{@code total} —— 参与预览的人数；</li>
     *   <li>{@code metAbove1800} —— 出勤分钟 &gt;= 1800 的人数（固定参照线，不是「按档位达标的人数」）；</li>
     *   <li>{@code changedFromCurrent} —— 与当前生效配置算出来的结论相比，{@code metRequired} 变化的人数。</li>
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

        @Schema(description = "与当前生效配置相比 metRequired 发生变化的人数", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "1")
        private Integer changedFromCurrent;

    }

}