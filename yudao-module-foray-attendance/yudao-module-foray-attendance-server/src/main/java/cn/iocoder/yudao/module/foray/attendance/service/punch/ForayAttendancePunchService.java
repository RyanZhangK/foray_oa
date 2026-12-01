package cn.iocoder.yudao.module.foray.attendance.service.punch;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCorrectReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 打卡 Service 接口。
 *
 * <p>所有「写」方法都<b>不接收 userId</b>：用户身份一律由实现类从登录态取，
 * 这是「禁止替他人打卡」红线在接口签名层的保证——调用方没有能力表达「替别人打卡」这件事。
 */
public interface ForayAttendancePunchService {

    /**
     * 打卡（签到 / 签退）。
     *
     * <p>幂等：同一 {@code clientRequestId} 重放只会返回同一条记录，不会多出一行；
     * 并发下由唯一键兜底（冲突时回查并返回已存在的记录，而不是报错）。
     *
     * @param reqVO 打卡请求（不含用户编号）
     * @return 打卡记录编号
     */
    Long createPunch(ForayAttendancePunchCreateReqVO reqVO);

    /**
     * 更正一条打卡。
     *
     * <p>追加新记录 + 原记录作废，绝不原地修改（历史版本指纹必须可复现）。
     *
     * @param id    被更正的打卡编号
     * @param reqVO 更正内容
     * @return 新记录的编号
     */
    Long correctPunch(Long id, ForayAttendancePunchCorrectReqVO reqVO);

    /**
     * 本人打卡分页。
     */
    PageResult<ForayAttendancePunchDO> getMyPunchPage(ForayAttendancePunchPageReqVO reqVO);

    /**
     * 管理端打卡分页。
     */
    PageResult<ForayAttendancePunchDO> getPunchPage(ForayAttendancePunchPageReqVO reqVO);

    /**
     * 取某用户某周的全部打卡（供周视图 / 结算使用）。
     *
     * @param userId    用户编号
     * @param weekStart 周一
     */
    List<ForayAttendancePunchDO> getPunchList(Long userId, LocalDate weekStart);

    /**
     * 取某用户最近一次某类型的打卡（页面回显）。
     */
    ForayAttendancePunchDO getLastPunch(Long userId, Integer punchType);

}