package cn.iocoder.yudao.module.foray.schedule.api.schedule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.schedule.api.schedule.dto.ForayScheduleRespDTO;
import cn.iocoder.yudao.module.foray.schedule.enums.ApiConstants;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 日程只读 RPC 服务。
 *
 * <p>只提供「按编号取」「按人取时间段内」两类查询：其它 foray 模块（例如考勤周结算要排除日程占用时间）
 * 只需要读，不需要写日程。写操作一律走管理后台 Controller 并带资源级权限，绝不跨模块暴露。
 *
 * @author foray
 */
@FeignClient(name = ApiConstants.NAME)
@Tag(name = "RPC 服务 - 日程")
public interface ForayScheduleApi {

    String PREFIX = ApiConstants.PREFIX + "/rpc";

    @GetMapping(PREFIX + "/get")
    @Operation(summary = "按编号获得日程（不含已删除、已取消）")
    @Parameter(name = "id", description = "日程编号", required = true, example = "1024")
    CommonResult<ForayScheduleRespDTO> getSchedule(@RequestParam("id") Long id);

    @GetMapping(PREFIX + "/list-by-user-and-period")
    @Operation(summary = "获得指定用户在时间窗内（与窗口有重叠）的日程")
    @Parameter(name = "userId", description = "用户编号", required = true)
    @Parameter(name = "startTime", description = "窗口起点（含）", required = true)
    @Parameter(name = "endTime", description = "窗口终点（含）", required = true)
    CommonResult<List<ForayScheduleRespDTO>> getScheduleListByUserAndPeriod(
            @RequestParam("userId") Long userId,
            @RequestParam("startTime") LocalDateTime startTime,
            @RequestParam("endTime") LocalDateTime endTime);

    @GetMapping(PREFIX + "/list-by-ids")
    @Operation(summary = "按编号批量获得日程")
    @Parameter(name = "ids", description = "日程编号数组", required = true)
    CommonResult<List<ForayScheduleRespDTO>> getScheduleList(@RequestParam("ids") Collection<Long> ids);

}