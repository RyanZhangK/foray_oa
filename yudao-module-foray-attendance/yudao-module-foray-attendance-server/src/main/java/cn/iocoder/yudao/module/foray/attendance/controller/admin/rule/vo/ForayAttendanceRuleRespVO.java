package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 考勤规则 Response VO（契约 §2.1）。
 *
 * <p>既是 {@code GET /list} 的数组元素，也是保留接口 {@code GET}（当前生效默认档）的返回体——
 * 两者同构，前端可以复用同一个类型。
 */
@Schema(description = "管理后台 - 考勤规则 Response VO")
@Data
public class ForayAttendanceRuleRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "规则名", example = "默认周出勤要求")
    private String name;

    @Schema(description = "档位键：稳定英文标识，如 default / rookie / manager / long_leave", example = "default")
    private String grade;

    @Schema(description = "每周最低有效工时（分钟）", example = "1800")
    private Integer requiredMinutesPerWeek;

    @Schema(description = "每周最低有效工时（小时），= 分钟 / 60，保留 4 位小数", example = "30.0000")
    private BigDecimal requiredHours;

    @Schema(description = "适用范围：ALL / USERS / DEPTS", example = "ALL")
    private String appliesTo;

    @Schema(description = "优先级，大者优先", example = "0")
    private Integer priority;

    @Schema(description = "状态：0 开启 / 1 关闭", example = "0")
    private Integer status;

    @Schema(description = "备注", example = "默认周出勤要求：不少于 30 小时")
    private String remark;

    @Schema(description = "创建时间", example = "2026-12-02 11:05:57")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @Schema(description = "挂靠列表；appliesTo='ALL' 时为空数组（不会为 null）",
            example = "[{\"targetType\":\"USER\",\"targetId\":12,\"targetName\":\"张三\"}]")
    private List<ForayAttendanceRuleTargetRespVO> targets;

}