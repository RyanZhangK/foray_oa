package cn.foray.oa.server.controller.admin.overview.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 总览响应：项目 / 事项 / 采购 / 考勤四块计数。
 *
 * <p>为什么把四块塞进一个响应而不是四个接口：总览页打开时一次要画四张卡片，
 * 分四次请求会让「同一屏上的数字互相打架」（例如事项列表刷新了、项目数还是旧的）。
 * 一次请求一次快照，页面上的数字天然一致。
 */
@Schema(description = "管理后台 - Foray 总览 Response VO")
@Data
public class ForayOverviewRespVO {

    @Schema(description = "可见的组部门编号；站长/维护员为全部组")
    private List<Long> visibleDeptIds;

    @Schema(description = "是否可见全部组")
    private Boolean allGroups;

    @Schema(description = "项目块")
    private ProjectBlock projects;

    @Schema(description = "事项块")
    private TaskBlock tasks;

    @Schema(description = "采购块")
    private ProcurementBlock procurement;

    @Schema(description = "考勤块")
    private AttendanceBlock attendance;

    @Schema(description = "管理后台 - 项目块")
    @Data
    public static class ProjectBlock {

        @Schema(description = "可见项目总数")
        private long total;

        @Schema(description = "进行中项目数")
        private long inProgress;

        @Schema(description = "筹备中项目数")
        private long preparing;

        @Schema(description = "已结束项目数")
        private long finished;

        @Schema(description = "已归档项目数")
        private long archived;
    }

    @Schema(description = "管理后台 - 事项块")
    @Data
    public static class TaskBlock {

        @Schema(description = "可见事项总数")
        private long total;

        @Schema(description = "未开始")
        private long notStarted;

        @Schema(description = "进行中")
        private long inProgress;

        @Schema(description = "受阻")
        private long blocked;

        @Schema(description = "已完成（以验收通过为准）")
        private long done;

        @Schema(description = "已取消")
        private long cancelled;

        @Schema(description = "逾期未完成数量")
        private long overdue;

        @Schema(description = "72 小时内到期数量")
        private long dueSoon;

        @Schema(description = "完成率，百分比整数；没有事项时为 0")
        private int completionRate;
    }

    @Schema(description = "管理后台 - 采购块")
    @Data
    public static class ProcurementBlock {

        @Schema(description = "可见采购单总数")
        private long total;

        @Schema(description = "待批复（leader_approval 为空）")
        private long pendingApproval;

        @Schema(description = "已批复未采购")
        private long approved;

        @Schema(description = "已采购")
        private long purchased;

        @Schema(description = "采购总额，两位小数")
        private java.math.BigDecimal totalAmount;
    }

    @Schema(description = "管理后台 - 考勤块")
    @Data
    public static class AttendanceBlock {

        @Schema(description = "本周已结算人数")
        private long settledMembers;

        @Schema(description = "本周达标人数（严格大于 30 小时）")
        private long okMembers;

        @Schema(description = "本周整周请假人数（不参与达标判定）")
        private long onLeaveMembers;

        @Schema(description = "本周异常（缺一端打卡）人次")
        private long anomalyMembers;

        @Schema(description = "达标率，百分比整数；没有结算数据时为 0")
        private int okRate;
    }

}