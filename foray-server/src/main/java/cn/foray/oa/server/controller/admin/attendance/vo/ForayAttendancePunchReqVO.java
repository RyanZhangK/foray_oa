package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 签到 / 签退 Request VO。
 *
 * <p>刻意<b>不接受时间参数</b>：时刻取服务端当前时间（Asia/Shanghai）。
 * 允许客户端报时刻就能「补签出任意时长」，这与用户拍板的
 * 「严格：必须有完整签到签退才计时长、不允许手工补时长」直接冲突。
 * 真需要补历史记录时走运维 SQL，并在文档里留痕，不走开放接口。
 */
@Schema(description = "管理后台 - 考勤签到/签退 Request VO")
@Data
public class ForayAttendancePunchReqVO {

    @Schema(description = "备注", example = "赛前加练")
    private String remark;

    /**
     * 保留一个「客户端时刻」仅为排障对照，不参与入库。
     *
     * <p>注释写在这里而不是文档里，是因为它极容易被误用；
     * 服务层不会读这个字段，测试里有断言锁住这一点。
     */
    @Schema(hidden = true)
    private LocalDateTime clientTime;

}