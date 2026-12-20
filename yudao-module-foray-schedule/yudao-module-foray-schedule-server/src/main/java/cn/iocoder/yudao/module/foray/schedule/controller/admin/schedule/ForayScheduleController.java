package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleCancelReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForaySchedulePageReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleParticipantUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleRespVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleSummaryRespVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleTimeUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForaySchedulePermissionService;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForayScheduleService;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForayScheduleTimeHelper;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertSet;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 管理后台 —— 日程。
 *
 * <p>鉴权是<b>两层</b>，都要有：
 * <ol>
 *   <li>接口级：{@code @PreAuthorize("@ss.hasPermission('foray:schedule:xxx')")}，回答「这个功能你能不能用」；</li>
 *   <li>资源级：Service 里的 {@link ForaySchedulePermissionService}，回答「这一条你能不能看 / 改」。</li>
 * </ol>
 * 只有接口级权限是不够的：任何有「日程查询」权限的人都能改 URL 里的 id 去翻别人的日程（IDOR），
 * 资源级判定必须在落库前对<b>真实记录</b>再做一次。
 *
 * @author foray
 */
@Tag(name = "管理后台 - 日程")
@RestController
@RequestMapping("/foray/schedule")
@Validated
public class ForayScheduleController {

    @Resource
    private ForayScheduleService scheduleService;

    @Resource
    private ForaySchedulePermissionService permissionService;

    @Resource
    private ForayScheduleParticipantMapper participantMapper;

    // ==================== 增删改 ====================

    @PostMapping("/create")
    @Operation(summary = "创建日程", description = "时间点或时间段；负责人缺省为当前登录用户")
    @PreAuthorize("@ss.hasPermission('foray:schedule:create')")
    public CommonResult<Long> createSchedule(@Valid @RequestBody ForayScheduleCreateReqVO createReqVO) {
        return success(scheduleService.createSchedule(createReqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新日程", description = "名称、描述、项目、负责人、参与人等；只改这些字段不会重建提醒")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> updateSchedule(@Valid @RequestBody ForayScheduleUpdateReqVO updateReqVO) {
        scheduleService.updateSchedule(updateReqVO);
        return success(true);
    }

    @PutMapping("/update-time")
    @Operation(summary = "调整日程时间", description = "改期必须走这个接口：它会作废旧提醒并按新时间重建")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> updateScheduleTime(@Valid @RequestBody ForayScheduleTimeUpdateReqVO updateReqVO) {
        scheduleService.updateScheduleTime(updateReqVO);
        return success(true);
    }

    @PutMapping("/update-participants")
    @Operation(summary = "更新日程参与人", description = "同时可转移负责人；参与人变更不影响已建立的提醒")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> updateParticipants(
            @Valid @RequestBody ForayScheduleParticipantUpdateReqVO updateReqVO) {
        scheduleService.updateParticipants(updateReqVO);
        return success(true);
    }

    @PutMapping("/cancel")
    @Operation(summary = "取消日程", description = "状态改为已取消，并作废其全部待发送提醒")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> cancelSchedule(@Valid @RequestBody ForayScheduleCancelReqVO cancelReqVO) {
        scheduleService.cancelSchedule(cancelReqVO.getId(), cancelReqVO.getReason());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除日程", description = "逻辑删除；先作废提醒与参与人，避免删除后仍触发通知")
    @Parameter(name = "id", description = "日程编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('foray:schedule:delete')")
    public CommonResult<Boolean> deleteSchedule(@RequestParam("id") Long id) {
        scheduleService.deleteSchedule(id);
        return success(true);
    }

    // ==================== 查询 ====================

    @GetMapping("/get")
    @Operation(summary = "获得日程详情")
    @Parameter(name = "id", description = "日程编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<ForayScheduleRespVO> getSchedule(@RequestParam("id") Long id) {
        // Service 内已做资源级可读校验：无权时直接抛 SCHEDULE_NO_READ_PERMISSION，不会返回 404 掩盖越权
        ForayScheduleDO schedule = scheduleService.getSchedule(id);
        return success(buildRespVO(schedule));
    }

    @GetMapping("/page")
    @Operation(summary = "获得日程分页", description = "普通用户只能翻到自己负责或参与的日程；管理员可看全部")
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<PageResult<ForayScheduleRespVO>> getSchedulePage(@Valid ForaySchedulePageReqVO pageReqVO) {
        PageResult<ForayScheduleDO> pageResult = scheduleService.getSchedulePage(pageReqVO);
        return success(new PageResult<>(buildRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/list-by-time-range")
    @Operation(summary = "获得时间范围内（有重叠）的日程列表", description = "日程视图与提醒外挂共用同一套重叠语义")
    @Parameter(name = "rangeStart", description = "范围起点（含）", required = true)
    @Parameter(name = "rangeEnd", description = "范围终点（不含）", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<List<ForayScheduleRespVO>> getScheduleListByTimeRange(
            @RequestParam("rangeStart") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeStart,
            @RequestParam("rangeEnd") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeEnd) {
        List<ForayScheduleDO> list = scheduleService.getScheduleListByTimeRange(rangeStart, rangeEnd);
        // 时间范围接口可能返回多条，逐条做可读过滤（不能因为「有条查询权限」就看到别人的日程标题）
        Long loginUserId = getLoginUserId();
        List<ForayScheduleDO> readable = list.stream()
                .filter(item -> permissionService.canRead(item, loginUserId))
                .toList();
        return success(buildRespVOList(readable));
    }

    @GetMapping("/list-by-user-and-period")
    @Operation(summary = "获得指定用户在时间范围内的日程",
            description = "userId 缺省为当前登录用户；结果按可读范围过滤，非管理员只能看到自己可读的日程")
    @Parameter(name = "userId", description = "用户编号，缺省当前登录用户")
    @Parameter(name = "rangeStart", description = "范围起点（含）", required = true)
    @Parameter(name = "rangeEnd", description = "范围终点（不含）", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<List<ForayScheduleRespVO>> getScheduleListByUserAndPeriod(
            @RequestParam(value = "userId", required = false) Long userId,
            @RequestParam("rangeStart") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeStart,
            @RequestParam("rangeEnd") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeEnd) {
        // 可读过滤统一在 Service 内完成，避免适配层与 Controller 各写一套口径
        List<ForayScheduleDO> list = scheduleService.getScheduleListByUserAndTimeRange(userId, rangeStart, rangeEnd);
        return success(buildRespVOList(list));
    }

    @GetMapping("/summary")
    @Operation(summary = "获得时间窗口内的日程汇总", description = "按类型与状态聚合，供日历头部数字用")
    @Parameter(name = "rangeStart", description = "范围起点（含）", required = true)
    @Parameter(name = "rangeEnd", description = "范围终点（不含）", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<ForayScheduleSummaryRespVO> getScheduleSummary(
            @RequestParam("rangeStart") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeStart,
            @RequestParam("rangeEnd") @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"}) LocalDateTime rangeEnd) {
        List<ForayScheduleDO> list = scheduleService.getScheduleListByTimeRange(rangeStart, rangeEnd);
        Long loginUserId = getLoginUserId();
        long nowMillis = System.currentTimeMillis();
        List<ForayScheduleDO> readable = list.stream()
                .filter(item -> permissionService.canRead(item, loginUserId))
                .toList();
        ForayScheduleSummaryRespVO summary = ForayScheduleSummaryRespVO.of(rangeStart, rangeEnd);
        summary.setOverlapCount((long) readable.size());
        summary.setPointCount(readable.stream()
                .filter(item -> ForayScheduleTypeEnum.POINT.getType().equals(item.getType())).count());
        summary.setPeriodCount(readable.stream()
                .filter(item -> ForayScheduleTypeEnum.PERIOD.getType().equals(item.getType())).count());
        summary.setOpenCount(readable.stream()
                .filter(item -> !ForayScheduleStatusEnum.DISPLAY_FINISHED.equals(ForayScheduleStatusEnum.derive(
                        item.getStatus(),
                        ForayScheduleTimeHelper.toEpochMilli(item.getStartTime()),
                        ForayScheduleTimeHelper.toEpochMilli(item.getEndTime()), nowMillis)))
                .filter(item -> ForayScheduleStatusEnum.isEffective(item.getStatus()))
                .count());
        return success(summary);
    }

    // ==================== 组装 ====================

    private ForayScheduleRespVO buildRespVO(ForayScheduleDO schedule) {
        ForayScheduleRespVO respVO = BeanUtils.toBean(schedule, ForayScheduleRespVO.class);
        if (schedule == null) {
            return respVO;
        }
        Long loginUserId = getLoginUserId();
        respVO.setDisplayStatus(ForayScheduleStatusEnum.derive(schedule.getStatus(),
                ForayScheduleTimeHelper.toEpochMilli(schedule.getStartTime()),
                ForayScheduleTimeHelper.toEpochMilli(schedule.getEndTime()), System.currentTimeMillis()));
        respVO.setCanEdit(permissionService.canWrite(schedule, loginUserId));
        var participants = participantMapper.selectListByScheduleId(schedule.getId());
        respVO.setParticipants(participants.stream()
                .map(item -> {
                    return ForayScheduleRespVO.Participant.of(item.getUserId(), item.getRole());
                })
                .toList());
        Integer currentRole = participantMapper.selectRole(schedule.getId(), loginUserId);
        respVO.setCurrentUserRole(currentRole != null ? currentRole
                : (loginUserId != null && loginUserId.equals(schedule.getOwnerUserId())
                ? ForayParticipantRoleEnum.OWNER.getRole() : null));
        return respVO;
    }

    private List<ForayScheduleRespVO> buildRespVOList(List<ForayScheduleDO> list) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        // 批量取参与人，避免 N+1：详情页逐条查会放大成 O(条数) 次 SQL
        var scheduleIds = convertSet(list, ForayScheduleDO::getId);
        var participants = participantMapper.selectListByScheduleIds(scheduleIds);
        Long loginUserId = getLoginUserId();
        long nowMillis = System.currentTimeMillis();
        return list.stream().map(schedule -> {
            ForayScheduleRespVO respVO = BeanUtils.toBean(schedule, ForayScheduleRespVO.class);
            respVO.setDisplayStatus(ForayScheduleStatusEnum.derive(schedule.getStatus(),
                    ForayScheduleTimeHelper.toEpochMilli(schedule.getStartTime()),
                    ForayScheduleTimeHelper.toEpochMilli(schedule.getEndTime()), nowMillis));
            respVO.setCanEdit(permissionService.canWrite(schedule, loginUserId));
            respVO.setParticipants(participants.stream()
                    .filter(item -> item.getScheduleId().equals(schedule.getId()))
                    .map(item -> {
                        return ForayScheduleRespVO.Participant.of(item.getUserId(), item.getRole());
                    })
                    .toList());
            Integer currentRole = participants.stream()
                    .filter(item -> item.getScheduleId().equals(schedule.getId())
                            && loginUserId != null && loginUserId.equals(item.getUserId()))
                    .map(item -> item.getRole())
                    .findFirst().orElse(null);
            respVO.setCurrentUserRole(currentRole != null ? currentRole
                    : (loginUserId != null && loginUserId.equals(schedule.getOwnerUserId())
                    ? ForayParticipantRoleEnum.OWNER.getRole() : null));
            return respVO;
        }).toList();
    }

}