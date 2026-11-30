package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayReleaseGateRespVO;

/**
 * 上线准入检查 Service：回答「现在能不能切流」。
 *
 * <p>门槛来自 {@code plan.md} 第 7 节第 1 条——「差异清单为空或逐条签认才允许切流」。
 * 这里把它翻译成几条可数的检查项，每条都能对着账本核对，
 * 不做「估计一下差不多可以了」这种判断。
 *
 * <p>只读：准入检查没有任何副作用。要放行就去把剩下的人工确认条目签认掉，
 * 而不是在这里点一下「通过」。
 */
public interface ForayReleaseGateService {

    /**
     * 执行准入检查。
     *
     * @return 逐项结果与总体结论
     */
    ForayReleaseGateRespVO getGate();

}