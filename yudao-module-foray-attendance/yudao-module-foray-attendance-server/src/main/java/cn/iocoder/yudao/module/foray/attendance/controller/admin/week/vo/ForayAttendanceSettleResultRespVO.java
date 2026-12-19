package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 一次结算批次的结果 Response VO。
 *
 * <p>{@code createdVersions + reusedVersions + failedUsers} 应等于 {@code userTotal}：
 * 只要这条等式不成立，说明有用户既没新增也没复用也没记失败，属于可观测性问题，值得告警。
 */
@Schema(description = "管理后台 - 考勤结算结果 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceSettleResultRespVO {

    @Schema(description = "考勤周周一", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    @Schema(description = "触发来源：1 定时任务 / 2 手动", example = "2")
    private Integer triggerSource;

    @Schema(description = "处理人数", example = "12")
    private Integer userTotal;

    @Schema(description = "新增版本数", example = "3")
    private Integer createdVersions;

    @Schema(description = "复用版本数（指纹未变，未新增）", example = "9")
    private Integer reusedVersions;

    @Schema(description = "失败人数", example = "0")
    private Integer failedUsers;

    @Schema(description = "失败的用户编号", example = "[]")
    private java.util.List<Long> failedUserIds;

    @Schema(description = "开始时间", example = "2026-12-07 02:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @Schema(description = "结束时间", example = "2026-12-07 02:00:03")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;

    @Schema(description = "本次结算场景：1 正常周结算 / 2 漏算补偿 / 3 变更重算；复用或混合批次可能为空", example = "1")
    private Integer settleScene;

    @Schema(description = "补偿批次剩余未处理人数（仅漏算补偿批次）", example = "0")
    private Integer remaining;

    @Schema(description = "按用户明细（每项带自己的场景，混合批次不会错标）")
    private java.util.List<Item> items;

    /**
     * 单个用户（单周）在本批次中的结算明细。
     */
    @Schema(description = "管理后台 - 考勤结算结果明细")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {

        @Schema(description = "用户编号", example = "1")
        private Long userId;

        @Schema(description = "考勤周周一", example = "2026-11-30")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate weekStartDate;

        @Schema(description = "本次结算场景：1 正常周结算 / 2 漏算补偿 / 3 变更重算；复用/失败为空", example = "1")
        private Integer settleScene;

        @Schema(description = "是否新增版本", example = "true")
        private Boolean created;

        @Schema(description = "是否复用已有版本（指纹未变）", example = "false")
        private Boolean reused;

        @Schema(description = "是否失败", example = "false")
        private Boolean failed;

    }

}
