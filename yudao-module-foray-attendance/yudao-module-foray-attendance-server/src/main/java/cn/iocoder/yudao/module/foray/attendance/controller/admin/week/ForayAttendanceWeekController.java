package cn.iocoder.yudao.module.foray.attendance.controller.admin.week;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekSettleReqVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 周结算与周视图。
 *
 * <p>两个关键语义：
 * <ul>
 *   <li>查询永远是「最新版本」：历史版本留在库里追溯，但界面上只该看到当前结论；</li>
 *   <li>「立即结算」是追加版本而不是覆盖：手动重算与定时任务用的是同一段逻辑，
 *       指纹没变就不会新增版本，所以点十次也只有一条新记录（如果有变化的话）。</li>
 * </ul>
 */
@Tag(name = "管理后台 - 考勤周结算")
@RestController
@RequestMapping("/foray/attendance/week")
@Validated
public class ForayAttendanceWeekController {

    @Resource
    private ForayAttendanceWeekService weekService;

    @GetMapping("/my")
    @Operation(summary = "获得我的本周 / 指定周考勤视图", description = "无快照时先实时结算再返回（settled=true，幂等不涨版本）；结算失败降级为只读预览（settled=false）")
    @Parameter(name = "weekStart", description = "周内任意一天，不传默认本周")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:query')")
    public CommonResult<ForayAttendanceWeekRespVO> getMyWeek(
            @RequestParam(value = "weekStart", required = false) LocalDate weekStart) {
        return success(weekService.getMyWeek(weekStart));
    }

    @GetMapping("/page")
    @Operation(summary = "获得周结算分页", description = "每人每周只返回最新版本")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:manage')")
    public CommonResult<PageResult<ForayAttendanceWeekRespVO>> getWeekPage(
            @Valid ForayAttendanceWeekPageReqVO reqVO) {
        PageResult<ForayAttendanceWeeklySummaryDO> page = weekService.getWeekPage(reqVO);
        List<ForayAttendanceWeekRespVO> list = new ArrayList<>(page.getList().size());
        for (ForayAttendanceWeeklySummaryDO summary : page.getList()) {
            list.add(ForayAttendanceConvert.convert(summary));
        }
        return success(new PageResult<>(list, page.getTotal()));
    }

    @GetMapping("/versions")
    @Operation(summary = "获得某人某周的全部结算版本", description = "追溯用：只读、按版本号升序")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:manage')")
    public CommonResult<List<ForayAttendanceWeekRespVO>> getWeekVersions(
            @RequestParam("userId") Long userId,
            @RequestParam("weekStart") LocalDate weekStart) {
        List<ForayAttendanceWeeklySummaryDO> versions = weekService.getWeekVersions(userId, weekStart);
        List<ForayAttendanceWeekRespVO> list = new ArrayList<>(versions.size());
        for (ForayAttendanceWeeklySummaryDO version : versions) {
            list.add(ForayAttendanceConvert.convert(version));
        }
        return success(list);
    }

    @PostMapping("/settle")
    @Operation(summary = "立即结算指定周", description = "与定时任务同一段逻辑：指纹未变不新增版本，旧版本保留；传 userId 则只结算该用户")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:settle')")
    public CommonResult<ForayAttendanceSettleResultRespVO> settleWeek(
            @Valid @RequestBody ForayAttendanceWeekSettleReqVO reqVO) {
        if (reqVO.getUserId() != null) {
            return success(weekService.settleSingleUser(reqVO.getUserId(), reqVO.getWeekStartDate(),
                    ForayAttendanceSettlementSourceEnum.MANUAL.getSource()));
        }
        return success(weekService.settleWeek(reqVO.getWeekStartDate(),
                ForayAttendanceSettlementSourceEnum.MANUAL.getSource()));
    }

    @GetMapping("/settlement-log/page")
    @Operation(summary = "获得结算批次日志分页", description = "「Job 跑了但没数据」与「Job 没跑」的区分依据")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:manage')")
    public CommonResult<PageResult<ForayAttendanceSettlementLogRespVO>> getSettlementLogPage(
            @Valid ForayAttendanceSettlementLogPageReqVO reqVO) {
        PageResult<ForayAttendanceSettlementLogDO> page = weekService.getSettlementLogPage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertLogList(page.getList()), page.getTotal()));
    }

}
