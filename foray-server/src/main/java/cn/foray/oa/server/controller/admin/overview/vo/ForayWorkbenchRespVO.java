package cn.foray.oa.server.controller.admin.overview.vo;

import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 工作台响应：我的待办、我的采购待批复、我的本周考勤、群体风险提示。
 *
 * <p>为什么在个人待办之外还给「群体风险」：数据质量页是给维护员看的全量清单，
 * 而队员打开工作台时更关心「本周有没有人要逾期了」这一眼信息。
 * 两者口径完全一致（都复用 {@code ForayMigrationQualityService}），只是范围不同。
 */
@Schema(description = "管理后台 - Foray 工作台 Response VO")
@Data
public class ForayWorkbenchRespVO {

    @Schema(description = "我的待办摘要（未完成且与我有关的事项）")
    private ForayWorkbenchSummaryRespDTO summary;

    @Schema(description = "我的待办事项列表，按截止边界升序、无截止排最后")
    private List<WorkbenchItem> items;

    @Schema(description = "待我批复的采购单数量")
    private Long pendingProcurementCount;

    @Schema(description = "我的本周考勤")
    private WeekCard attendance;

    @Schema(description = "群体风险提示（全量口径，任何角色都能看到）")
    private List<QualityCell> risks;

    @Schema(description = "管理后台 - 工作台事项条目")
    @Data
    public static class WorkbenchItem implements Serializable {

        @Schema(description = "事项编号")
        private Long id;

        @Schema(description = "事项名称")
        private String name;

        @Schema(description = "主项目编号，可能为空（失效关联）")
        private Long projectId;

        @Schema(description = "执行状态文案")
        private String execStatusLabel;

        @Schema(description = "优先级")
        private String priority;

        @Schema(description = "截止边界（epoch 毫秒），无截止时为 null")
        private Long dueBoundary;

        @Schema(description = "是否仅日期精度")
        private Boolean dueDateOnly;

        @Schema(description = "是否已逾期")
        private Boolean overdue;

        @Schema(description = "是否 72 小时内临期")
        private Boolean dueSoon;
    }

    @Schema(description = "管理后台 - 本周考勤卡片")
    @Data
    public static class WeekCard implements Serializable {

        @Schema(description = "周起始（周一），ISO 日期")
        private String weekStart;

        @Schema(description = "本周时长（小时），未结算时为 null")
        private java.math.BigDecimal hours;

        @Schema(description = "是否达标（严格大于 30 小时）")
        private Boolean ok;

        @Schema(description = "本周是否整周请假（不参与达标判定）")
        private Boolean onLeave;

        @Schema(description = "异常打卡天数（缺一端）")
        private Integer anomalyCount;

        @Schema(description = "是否已结算")
        private Boolean settled;
    }

    @Schema(description = "管理后台 - 数据质量单元（与数据质量页共用结构）")
    @Data
    public static class QualityCell implements Serializable {

        @Schema(description = "问题种类，小写下划线")
        private String kind;

        @Schema(description = "问题种类中文名")
        private String kindLabel;

        @Schema(description = "问题条目数")
        private Long count;

        @Schema(description = "一句话说明，用于页面提示")
        private String hint;
    }

}