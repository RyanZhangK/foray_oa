package cn.foray.oa.server.service.legacy;

import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyCutoverRespVO;
import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyReadonlyRespVO;
import cn.foray.oa.server.dal.dataobject.legacy.ForayLegacyCutoverDO;
import cn.foray.oa.server.dal.mysql.legacy.ForayLegacyCutoverMapper;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 切流台账实现。
 *
 * <p>最要紧的一条设计：<b>默认放行</b>。探针在以下任何情况下都返回 {@code readOnly = false}：
 * 台账里没这个人、这个人的最新一行是 false、甚至查台账时数据库报错。
 * 只有「明确记录过 cutover = true」才置只读。
 *
 * <p>反过来写（默认只读、名单里的人才放行）在代码上更「安全」，但业务上会出事：
 * 台账少一行、查询失败一次，就会把没切的人挡在旧门户外，而那时新系统可能还没演练完。
 */
@Slf4j
@Service
public class ForayLegacyCutoverServiceImpl implements ForayLegacyCutoverService {

    private static final String REASON_CUTOVER =
            "你已迁移到新 OA，旧门户只读。请到新系统继续操作。";
    private static final String REASON_OPEN = "该用户尚未切换，旧门户照常可用";

    private static final int MAX_STEPS = 50;

    @Resource
    private ForayLegacyCutoverMapper cutoverMapper;

    @Resource
    private AdminUserService adminUserService;

    @Override
    public ForayLegacyReadonlyRespVO probe(Long userId) {
        ForayLegacyReadonlyRespVO resp = new ForayLegacyReadonlyRespVO();
        resp.setForayUserId(userId);
        resp.setReadOnly(false);
        resp.setReason(REASON_OPEN);
        if (userId == null) {
            // 旧门户没传 userId 时不能一律拦下：那会让所有人在一次前端改动后就进不去，
            // 而真正的问题是旧门户的调用方式，不是这些用户。
            resp.setReason("缺少用户编号，按未切换处理");
            return resp;
        }
        ForayLegacyCutoverDO latest;
        try {
            latest = cutoverMapper.selectLatestByUserId(userId);
        } catch (RuntimeException ex) {
            // 查台账失败也按未切换处理：宁可漏切（用户还能用旧门户，数据不会错），
            // 不可误切（用户被挡在两地之外，什么活都干不了）。
            log.warn("[probe] 查切流台账失败，按未切换放行 userId={}", userId, ex);
            resp.setReason("切流台账暂不可用，按未切换处理");
            return resp;
        }
        if (latest == null || !Boolean.TRUE.equals(latest.getCutover())) {
            return resp;
        }
        resp.setReadOnly(true);
        resp.setReason(REASON_CUTOVER);
        resp.setBatchNo(latest.getBatchNo());
        return resp;
    }

    @Override
    public List<ForayLegacyCutoverRespVO> list() {
        List<ForayLegacyCutoverDO> rows = cutoverMapper.selectListRecent();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, AdminUserDO> users = loadUsers(rows);
        List<ForayLegacyCutoverRespVO> result = new ArrayList<>(rows.size());
        for (ForayLegacyCutoverDO row : rows) {
            result.add(toResp(row, users.get(row.getUserId())));
        }
        return result;
    }

    /**
     * 追加一次切流。{@code synchronized} 串行化「读最新 → 记 prev → 追加」这三步，
     * 避免两个并发请求都基于同一行 prev 追加，导致台账顺序错乱、探针读到过期状态。
     *
     * <p>这里锁的是整个服务实例的方法（低频人工运维操作，串行无代价）；多实例部署时
     * 单靠进程内锁不够，需要 {@code selectLatestByUserId} 走 {@code FOR UPDATE} 行锁，
     * 但本次是模块化单体单实例，不做这种过度设计。
     */
    @Override
    public synchronized ForayLegacyCutoverRespVO change(Long userId, Boolean cutover, String batchNo, String note) {
        ForayLegacyCutoverDO latest = cutoverMapper.selectLatestByUserId(userId);
        ForayLegacyCutoverDO row = new ForayLegacyCutoverDO();
        row.setUserId(userId);
        row.setCutover(Boolean.TRUE.equals(cutover));
        // prev_cutover 由服务端记录，不由调用方传：
        // 手册要求「改之前先把 prev_cutover 记下来」，但人会忘，代码不会。
        // 首条记录为 null，表示「这个人从来没进过试行名单」。
        row.setPrevCutover(latest == null ? null : latest.getCutover());
        row.setBatchNo(trimToNull(batchNo));
        row.setNote(trimToNull(note));
        cutoverMapper.insert(row);
        log.warn("[change] 切流台账追加：userId={} cutover={} prev={} batch={} note={}",
                userId, row.getCutover(), row.getPrevCutover(), row.getBatchNo(), row.getNote());
        return toResp(row, loadUsers(List.of(row)).get(userId));
    }

    /**
     * 反悔演练。同样 {@code synchronized}：与 {@link #change} 互斥，保证回退核对的是
     * 「刚刚那一刻」的最新状态，而不是与某个切流请求交错后基于过期数据回退。
     */
    @Override
    public synchronized ForayLegacyCutoverRespVO.RehearseRespVO rehearse(String batchNo, Integer steps) {
        int requested = steps == null || steps < 1 ? 1 : Math.min(steps, MAX_STEPS);
        List<ForayLegacyCutoverDO> candidates = new ArrayList<>();
        if (batchNo == null || batchNo.isBlank()) {
            // 没指定批次就退全表：取最后切的那些人
            for (ForayLegacyCutoverDO row : cutoverMapper.selectListRecent()) {
                addIfStillCutover(row, candidates);
            }
        } else {
            for (ForayLegacyCutoverDO row : cutoverMapper.selectListByBatchNo(batchNo.trim())) {
                addIfStillCutover(row, candidates);
            }
        }

        List<ForayLegacyCutoverRespVO.RehearseStep> stepResults = new ArrayList<>();
        int reverted = 0;
        // 逐个回退：一次只动一个人的状态。
        // 一次全撤看起来干脆，但真出事时要的是「能停在任何一步」，
        // 而不是把所有人同时放回旧门户——那会让旧门户瞬间被灌满写入。
        for (ForayLegacyCutoverDO current : candidates) {
            if (reverted >= requested) {
                break;
            }
            if (!addIfNotSeen(stepResults, current.getUserId())) {
                continue;
            }
            // 回到 prev_cutover；prev 为 null 说明首条记录，回退即「从未切过」= false
            boolean restoreTo = Boolean.TRUE.equals(current.getPrevCutover());
            ForayLegacyCutoverDO row = new ForayLegacyCutoverDO();
            row.setUserId(current.getUserId());
            row.setCutover(restoreTo);
            row.setPrevCutover(current.getCutover());
            row.setBatchNo(current.getBatchNo());
            row.setNote("反悔演练回退：恢复到 " + restoreTo);
            cutoverMapper.insert(row);
            ForayLegacyCutoverRespVO.RehearseStep step = new ForayLegacyCutoverRespVO.RehearseStep();
            step.setUserId(current.getUserId());
            step.setRestoredTo(restoreTo);
            step.setChanged(!Boolean.valueOf(restoreTo).equals(current.getCutover()));
            stepResults.set(stepResults.size() - 1, step);
            reverted++;
        }

        ForayLegacyCutoverRespVO.RehearseRespVO resp = new ForayLegacyCutoverRespVO.RehearseRespVO();
        resp.setBatchNo(batchNo);
        resp.setRequested(requested);
        resp.setReverted(reverted);
        resp.setSteps(stepResults);
        resp.setRemaining(countStillCutover());
        log.warn("[rehearse] batch={} requested={} reverted={} remaining={}",
                batchNo, requested, reverted, resp.getRemaining());
        return resp;
    }

    private void addIfStillCutover(ForayLegacyCutoverDO row, List<ForayLegacyCutoverDO> out) {
        // 候选按 id 倒序给的，但同一用户可能出现多行；只收「当前仍处于已切状态」的
        if (!Boolean.TRUE.equals(row.getCutover())) {
            return;
        }
        ForayLegacyCutoverDO latest = cutoverMapper.selectLatestByUserId(row.getUserId());
        if (latest != null && Boolean.TRUE.equals(latest.getCutover()) && latest.getId().equals(row.getId())) {
            out.add(row);
        }
    }

    /**
     * 占位去重：先塞一个空 step 占位，真正处理时再替换。
     * 返回 false 表示这个用户已经处理过，跳过。
     */
    private boolean addIfNotSeen(List<ForayLegacyCutoverRespVO.RehearseStep> steps, Long userId) {
        for (ForayLegacyCutoverRespVO.RehearseStep step : steps) {
            if (userId.equals(step.getUserId())) {
                return false;
            }
        }
        ForayLegacyCutoverRespVO.RehearseStep placeholder = new ForayLegacyCutoverRespVO.RehearseStep();
        placeholder.setUserId(userId);
        steps.add(placeholder);
        return true;
    }

    private int countStillCutover() {
        Map<Long, Boolean> latestByUser = new LinkedHashMap<>();
        for (ForayLegacyCutoverDO row : cutoverMapper.selectListRecent()) {
            latestByUser.putIfAbsent(row.getUserId(), row.getCutover());
        }
        int count = 0;
        for (Boolean cutover : latestByUser.values()) {
            if (Boolean.TRUE.equals(cutover)) {
                count++;
            }
        }
        return count;
    }

    private Map<Long, AdminUserDO> loadUsers(List<ForayLegacyCutoverDO> rows) {
        Map<Long, AdminUserDO> users = new LinkedHashMap<>();
        for (ForayLegacyCutoverDO row : rows) {
            Long userId = row.getUserId();
            if (userId == null || users.containsKey(userId)) {
                continue;
            }
            try {
                users.put(userId, adminUserService.getUser(userId));
            } catch (RuntimeException ex) {
                // 用户被删了不该让整个台账打不开
                log.debug("[loadUsers] 取用户失败 userId={}", userId, ex);
                users.put(userId, null);
            }
        }
        return users;
    }

    private static ForayLegacyCutoverRespVO toResp(ForayLegacyCutoverDO row, AdminUserDO user) {
        ForayLegacyCutoverRespVO vo = new ForayLegacyCutoverRespVO();
        vo.setId(row.getId());
        vo.setUserId(row.getUserId());
        vo.setCutover(row.getCutover());
        vo.setPrevCutover(row.getPrevCutover());
        vo.setBatchNo(row.getBatchNo());
        vo.setNote(row.getNote());
        vo.setCreateTime(row.getCreateTime() == null
                ? null
                : row.getCreateTime().atZone(ForayDueRule.ZONE).toInstant().toEpochMilli());
        if (user != null) {
            vo.setUsername(user.getUsername());
            vo.setNickname(user.getNickname());
        }
        return vo;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}