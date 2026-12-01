package cn.iocoder.yudao.module.foray.attendance.service.duty;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceDutyModeEnum;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDutyMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.DUTY_MODE_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.DUTY_NOT_EXISTS;

/**
 * 值日 Service 实现。
 *
 * <p>优先级规则（旧门户行为，不能改）：<b>按日期 &gt; 按星期</b>。
 * 今天有人单独排了值日，就用今天的；今天没人排，才回落到「每周二都轮到你」这种长期规则。
 * 语义是：临时安排覆盖长期规则，而不是叠加——否则某天会同时出现两个值日人。
 */
@Service
@Slf4j
public class ForayAttendanceDutyServiceImpl implements ForayAttendanceDutyService {

    @Resource
    private ForayAttendanceDutyMapper dutyMapper;

    @Override
    public int createDuty(ForayAttendanceDutyCreateReqVO reqVO) {
        ForayAttendanceDutyModeEnum mode = ForayAttendanceDutyModeEnum.of(reqVO.getDutyDate(), reqVO.getWeekday());
        if (mode == null) {
            // 两个都不传、或都传：无法判断这是「今天的临时安排」还是「每周二的长期规则」
            throw exception(DUTY_MODE_INVALID);
        }
        int created = 0;
        int sort = 0;
        // 同一批里重复登记的人只算一次：判重只看库里的记录是发现不了「这次请求里自己重复」的
        Set<Long> processed = new HashSet<>();
        for (Long userId : reqVO.getUserIds()) {
            if (userId == null || !processed.add(userId)) {
                continue;
            }
            ForayAttendanceDutyDO existing = mode == ForayAttendanceDutyModeEnum.DATE
                    ? dutyMapper.selectByDutyDateAndUserId(reqVO.getDutyDate(), userId)
                    : dutyMapper.selectByWeekdayAndUserId(reqVO.getWeekday(), userId);
            if (existing != null) {
                // 重复登记直接跳过而不是报错：批量提交时一个人重复不应让整批失败
                log.info("[createDuty][值日({}) 用户({}) 已登记({})，跳过]", mode, userId, existing.getId());
                continue;
            }
            ForayAttendanceDutyDO duty = ForayAttendanceDutyDO.builder()
                    .dutyDate(mode == ForayAttendanceDutyModeEnum.DATE ? reqVO.getDutyDate() : null)
                    .weekday(mode == ForayAttendanceDutyModeEnum.WEEKDAY ? reqVO.getWeekday() : null)
                    .dutyKey(ForayAttendanceDutyDO.buildDutyKey(
                            mode == ForayAttendanceDutyModeEnum.DATE ? reqVO.getDutyDate() : null,
                            mode == ForayAttendanceDutyModeEnum.WEEKDAY ? reqVO.getWeekday() : null))
                    .userId(userId)
                    .sort(sort++)
                    .remark(reqVO.getRemark())
                    .build();
            try {
                dutyMapper.insert(duty);
            } catch (DuplicateKeyException ex) {
                // 两个管理员同时登记同一个人：数据库唯一键兜住了，这里退化成「跳过」而不是整批 500
                log.warn("[createDuty][值日({}) 用户({}) 并发撞唯一键，跳过]", mode, userId);
                continue;
            }
            created++;
        }
        return created;
    }

    @Override
    public void deleteDuty(Long id) {
        if (dutyMapper.selectById(id) == null) {
            throw exception(DUTY_NOT_EXISTS);
        }
        dutyMapper.deleteById(id);
    }

    @Override
    public PageResult<ForayAttendanceDutyDO> getDutyPage(ForayAttendanceDutyPageReqVO reqVO) {
        return dutyMapper.selectPage(reqVO);
    }

    @Override
    public ForayAttendanceDutyDayRespVO getDutyOfDay(LocalDate dutyDate) {
        LocalDate day = dutyDate == null ? LocalDate.now(ForayAttendanceCalculator.ZONE) : dutyDate;
        List<ForayAttendanceDutyDO> dateRows = dutyMapper.selectListByDutyDate(day);
        Integer weekday = ForayAttendanceCalculator.weekdayOf(day);
        List<ForayAttendanceDutyDO> weekdayRows = dutyMapper.selectListByWeekday(weekday);
        ForayAttendanceDutyDayRespVO respVO = new ForayAttendanceDutyDayRespVO();
        respVO.setDutyDate(day);
        List<Long> dateUserIds = new ArrayList<>(dateRows.size());
        for (ForayAttendanceDutyDO row : dateRows) {
            dateUserIds.add(row.getUserId());
        }
        List<Long> weekdayUserIds = new ArrayList<>(weekdayRows.size());
        for (ForayAttendanceDutyDO row : weekdayRows) {
            weekdayUserIds.add(row.getUserId());
        }
        List<Long> effective = ForayAttendanceDutyModeEnum.preferDateRows(dateUserIds, weekdayUserIds);
        respVO.setUserIds(effective);
        if (!dateUserIds.isEmpty()) {
            respVO.setMode(ForayAttendanceDutyModeEnum.DATE.getMode());
        } else if (!weekdayUserIds.isEmpty()) {
            respVO.setMode(ForayAttendanceDutyModeEnum.WEEKDAY.getMode());
        }
        return respVO;
    }

    @Override
    public List<Long> getDutyUserIdsOfDay(LocalDate dutyDate) {
        ForayAttendanceDutyDayRespVO respVO = getDutyOfDay(dutyDate);
        return respVO.getUserIds() == null ? List.of() : respVO.getUserIds();
    }

}
