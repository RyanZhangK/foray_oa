package cn.foray.oa.server.service.legacy;

import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyCutoverRespVO;
import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyReadonlyRespVO;

import java.util.List;

/**
 * 旧门户切流台账。
 *
 * <p>职责只有两件事：
 * <ol>
 *   <li><b>回答探针</b>：这个用户现在该不该只读（旧门户每次开页面都会问）；</li>
 *   <li><b>记录改动</b>：谁被切了、谁被放行了、之前是什么状态。</li>
 * </ol>
 *
 * <p>刻意<strong>不提供</strong>「批量切断所有人」的接口。批量切流是组织动作，
 * 该由手册里那六步一步步走；一旦做成一个按钮，误点的代价是所有人同时失去旧门户。
 */
public interface ForayLegacyCutoverService {

    /**
     * 探针：该用户是否应只读。
     *
     * <p>纯读，不写任何表。找不到该用户或从未切过，一律返回 {@code readOnly = false}——
     * 默认放行是这条链路最重要的安全属性：宁可漏切，不可误切。
     */
    ForayLegacyReadonlyRespVO probe(Long userId);

    /**
     * 台账列表，最新的在前。
     */
    List<ForayLegacyCutoverRespVO> list();

    /**
     * 改某人状态，追加一行台账。
     *
     * <p>{@code prevCutover} 由服务端按「当前最新一行」自动记录，不由调用方传。
     */
    ForayLegacyCutoverRespVO change(Long userId, Boolean cutover, String batchNo, String note);

    /**
     * 反悔演练：从该批次里最后切的一个人开始，一次只回退一个人。
     *
     * @param batchNo 批次号；为空时退全表最后切的
     * @param steps   回退几步，默认 1
     */
    ForayLegacyCutoverRespVO.RehearseRespVO rehearse(String batchNo, Integer steps);
}