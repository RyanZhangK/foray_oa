package cn.foray.oa.server.service.notice;

import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishLogRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishReqVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticeRespVO;
import cn.foray.oa.server.dal.dataobject.notice.ForayNoticeDO;
import cn.foray.oa.server.dal.dataobject.notice.ForayNoticeReceiverDO;
import cn.foray.oa.server.dal.mysql.notice.ForayNoticeMapper;
import cn.foray.oa.server.dal.mysql.notice.ForayNoticeReceiverMapper;
import cn.foray.oa.server.service.audit.ForayAuditRecorder;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.service.notice.ForayNoticeErrorCodes.NOTICE_NOT_FOUND;
import static cn.foray.oa.server.service.notice.ForayNoticeErrorCodes.NOTICE_NOT_RECEIVED;
import static cn.foray.oa.server.service.notice.ForayNoticeErrorCodes.NOTICE_RECEIVER_EMPTY;
import static cn.foray.oa.server.service.notice.ForayNoticeErrorCodes.NOTICE_SCOPE_DEPT_REQUIRED;

/**
 * 通知实现。
 */
@Slf4j
@Service
public class ForayNoticeServiceImpl implements ForayNoticeService {

    /**
     * 尚未接入的投递通道。
     *
     * <p>飞书消息在 yudao 侧是审批动作的通知，不具备「按人推站内信」的能力；
     * 短信通道没有采购。所以这里如实返回「仅有站内信」，而不是伪造一个 sending 状态。
     */
    private static final List<String> PENDING_CHANNELS = List.of("feishu");

    /** 启用状态（{@code system_users.status}）。 */
    private static final Integer USER_STATUS_ENABLE = 0;

    /**
     * 字段名不能叫 `forayNoticeMapper`：yudao 的 system 模块里有个同名的 {@code NoticeMapper}，
     * 而 {@code @Resource} 先按字段名匹配，会注入成那个 JDK 动态代理，启动直接失败。
     */
    @Resource
    private ForayNoticeMapper forayNoticeMapper;

    /** 同上：避开 yudao 的同类命名。 */
    @Resource
    private ForayNoticeReceiverMapper forayNoticeReceiverMapper;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private AdminUserService adminUserService;

    @Resource
    private DeptService deptService;

    @Resource
    private ForayAuditRecorder auditRecorder;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ForayNoticePublishRespVO publish(Long operatorId, ForayNoticePublishReqVO reqVO) {
        List<Long> scopeDeptIds = resolveScopeDepts(operatorId, reqVO);
        List<AdminUserDO> receivers = resolveReceivers(reqVO.getScopeType(), scopeDeptIds);
        if (receivers.isEmpty()) {
            throw new ServiceException(NOTICE_RECEIVER_EMPTY);
        }

        ForayNoticeDO notice = new ForayNoticeDO();
        notice.setTitle(reqVO.getTitle().trim());
        notice.setContent(reqVO.getContent().trim());
        notice.setScopeType(reqVO.getScopeType());
        notice.setScopeDeptIds(scopeDeptIds.isEmpty() ? null : joinIds(scopeDeptIds));
        notice.setPublisherId(operatorId);
        notice.setPublishTime(LocalDateTime.now());
        notice.setRevoked(false);
        forayNoticeMapper.insert(notice);

        // 站内信写入即送达；这里不产生 status=0（待发送）的行。
        List<ForayNoticeReceiverDO> receiverRows = new ArrayList<>(receivers.size());
        for (AdminUserDO user : receivers) {
            ForayNoticeReceiverDO row = new ForayNoticeReceiverDO();
            row.setNoticeId(notice.getId());
            row.setUserId(user.getId());
            row.setDeliveryStatus(ForayNoticeReceiverDO.DELIVERY_DELIVERED);
            receiverRows.add(row);
        }
        forayNoticeReceiverMapper.insertBatch(receiverRows);

        auditRecorder.record("notice.publish", "notice", notice.getId(), null,
                ForayAuditRecorder.snapshot(
                        "title", notice.getTitle(),
                        "scopeType", notice.getScopeType(),
                        "scopeDeptIds", notice.getScopeDeptIds(),
                        "receiverCount", receiverRows.size()));

        ForayNoticePublishRespVO respVO = new ForayNoticePublishRespVO();
        respVO.setNoticeId(notice.getId());
        respVO.setReceiverCount(receiverRows.size());
        respVO.setDeliveredCount(receiverRows.size());
        respVO.setFailedCount(0);
        respVO.setPendingChannels(PENDING_CHANNELS);
        return respVO;
    }

    @Override
    public PageResult<ForayNoticeRespVO> getMyPage(Long userId, PageParam pageParam) {
        PageResult<ForayNoticeReceiverDO> page = forayNoticeReceiverMapper.selectPageByUser(userId, pageParam);
        if (page.getList().isEmpty()) {
            return PageResult.empty();
        }
        Set<Long> noticeIds = page.getList().stream().map(ForayNoticeReceiverDO::getNoticeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, ForayNoticeDO> noticeMap = forayNoticeMapper.selectListByIds(noticeIds).stream()
                .collect(Collectors.toMap(ForayNoticeDO::getId, n -> n));
        Map<Long, AdminUserDO> publisherMap = adminUserService.getUserMap(noticeMap.values().stream()
                .map(ForayNoticeDO::getPublisherId).filter(Objects::nonNull).collect(Collectors.toSet()));

        List<ForayNoticeRespVO> list = new ArrayList<>(page.getList().size());
        for (ForayNoticeReceiverDO receiver : page.getList()) {
            ForayNoticeDO notice = noticeMap.get(receiver.getNoticeId());
            if (notice == null) {
                // 通知行被物理删除的极端情况：投递记录还在，但不该凭空造一条内容出来。
                log.warn("[getMyPage][投递记录({}) 找不到通知({})]", receiver.getId(), receiver.getNoticeId());
                continue;
            }
            ForayNoticeRespVO respVO = new ForayNoticeRespVO();
            respVO.setId(notice.getId());
            respVO.setTitle(notice.getTitle());
            respVO.setContent(notice.getContent());
            respVO.setPublishTime(notice.getPublishTime());
            respVO.setReadTime(receiver.getReadTime());
            respVO.setRead(receiver.getReadTime() != null);
            AdminUserDO publisher = notice.getPublisherId() == null ? null : publisherMap.get(notice.getPublisherId());
            respVO.setPublisherName(publisher == null ? null : publisher.getNickname());
            list.add(respVO);
        }
        return new PageResult<>(list, page.getTotal());
    }

    @Override
    public void markRead(Long userId, Long noticeId) {
        ForayNoticeReceiverDO receiver = forayNoticeReceiverMapper.selectByNoticeAndUser(noticeId, userId);
        if (receiver == null) {
            throw new ServiceException(NOTICE_NOT_RECEIVED);
        }
        // 已撤销的通知不在「我的通知」里，也就不该还能被标记已读——
        // 前端拿着旧页面点已读时会走到这里，返回「不存在」比静默成功更诚实。
        ForayNoticeDO notice = forayNoticeMapper.selectById(noticeId);
        if (notice == null || Boolean.TRUE.equals(notice.getRevoked())) {
            throw new ServiceException(NOTICE_NOT_FOUND);
        }
        if (receiver.getReadTime() != null) {
            // 幂等：重复点已读不改变首次已读时间。
            return;
        }
        receiver.setReadTime(LocalDateTime.now());
        forayNoticeReceiverMapper.updateById(receiver);
    }

    @Override
    public Long getUnreadCount(Long userId) {
        return forayNoticeReceiverMapper.selectUnreadCount(userId);
    }

    @Override
    public PageResult<ForayNoticePublishLogRespVO> getPublishLogs(PageParam pageParam) {
        PageResult<ForayNoticeDO> page = forayNoticeMapper.selectPage(pageParam);
        if (page.getList().isEmpty()) {
            return PageResult.empty();
        }
        List<Long> noticeIds = page.getList().stream().map(ForayNoticeDO::getId).toList();
        Map<Long, List<ForayNoticeReceiverDO>> receiverMap = forayNoticeReceiverMapper.selectListByNoticeIds(noticeIds)
                .stream().collect(Collectors.groupingBy(ForayNoticeReceiverDO::getNoticeId));

        Set<Long> deptIds = page.getList().stream().map(ForayNoticeDO::getScopeDeptIds)
                .filter(Objects::nonNull).flatMap(raw -> parseIds(raw).stream()).collect(Collectors.toSet());
        Map<Long, String> deptNameMap = deptIds.isEmpty() ? Map.of() : deptService.getDeptList(deptIds).stream()
                .collect(Collectors.toMap(DeptDO::getId, DeptDO::getName, (a, b) -> a));
        Map<Long, AdminUserDO> publisherMap = adminUserService.getUserMap(page.getList().stream()
                .map(ForayNoticeDO::getPublisherId).filter(Objects::nonNull).collect(Collectors.toSet()));

        List<ForayNoticePublishLogRespVO> list = new ArrayList<>(page.getList().size());
        for (ForayNoticeDO notice : page.getList()) {
            List<ForayNoticeReceiverDO> rows = receiverMap.getOrDefault(notice.getId(), List.of());
            ForayNoticePublishLogRespVO respVO = new ForayNoticePublishLogRespVO();
            respVO.setId(notice.getId());
            respVO.setTitle(notice.getTitle());
            respVO.setContent(notice.getContent());
            respVO.setScopeType(notice.getScopeType());
            List<Long> scopeIds = notice.getScopeDeptIds() == null ? List.of() : parseIds(notice.getScopeDeptIds());
            respVO.setScopeDeptIds(scopeIds);
            respVO.setScopeDeptNames(scopeIds.stream().map(id -> deptNameMap.getOrDefault(id, "#" + id)).toList());
            respVO.setPublisherId(notice.getPublisherId());
            AdminUserDO publisher = notice.getPublisherId() == null ? null : publisherMap.get(notice.getPublisherId());
            respVO.setPublisherName(publisher == null ? null : publisher.getNickname());
            respVO.setPublishTime(notice.getPublishTime());
            respVO.setRevoked(Boolean.TRUE.equals(notice.getRevoked()));
            respVO.setReceiverCount(rows.size());
            respVO.setDeliveredCount((int) rows.stream()
                    .filter(r -> ForayNoticeReceiverDO.DELIVERY_DELIVERED.equals(r.getDeliveryStatus())).count());
            respVO.setFailedCount((int) rows.stream()
                    .filter(r -> ForayNoticeReceiverDO.DELIVERY_FAILED.equals(r.getDeliveryStatus())).count());
            respVO.setReadCount((int) rows.stream().filter(r -> r.getReadTime() != null).count());
            respVO.setFailReasons(aggregateFailReasons(rows));
            list.add(respVO);
        }
        return new PageResult<>(list, page.getTotal());
    }

    /**
     * 校验并归一发布范围：按组发布时，请求的组必须全部落在调用者的可见范围内。
     *
     * <p>这里与成员目录的「越界直接剔除」<b>故意不一致</b>：查询是被动的（少一个人少一行，用户看得出来），
     * 发布是主动的（少一个组就是有人收不到，而发布者以为发了）。所以越界要报错，不能静默缩小范围。
     */
    private List<Long> resolveScopeDepts(Long operatorId, ForayNoticePublishReqVO reqVO) {
        if (!ForayNoticeDO.SCOPE_DEPT.equals(reqVO.getScopeType())) {
            return List.of();
        }
        if (reqVO.getScopeDeptIds() == null || reqVO.getScopeDeptIds().isEmpty()) {
            throw new ServiceException(NOTICE_SCOPE_DEPT_REQUIRED);
        }
        Set<Long> visible = dataScopeHelper.viewableDeptIds(dataScopeHelper.resolve(operatorId));
        Set<Long> requested = new LinkedHashSet<>();
        for (Long deptId : reqVO.getScopeDeptIds()) {
            if (deptId == null) {
                continue;
            }
            if (!visible.contains(deptId)) {
                throw new ServiceException(NO_DATA_PERMISSION);
            }
            requested.add(deptId);
        }
        if (requested.isEmpty()) {
            throw new ServiceException(NOTICE_SCOPE_DEPT_REQUIRED);
        }
        return new ArrayList<>(requested);
    }

    /**
     * 解析收件人：全队 = 所有启用用户；按组 = 指定组内的启用用户。
     *
     * <p>只发在职（status=0）：给离职账号投递站内信没有意义，也没有人会看到。
     */
    private List<AdminUserDO> resolveReceivers(Integer scopeType, List<Long> scopeDeptIds) {
        List<AdminUserDO> candidates = ForayNoticeDO.SCOPE_DEPT.equals(scopeType)
                ? adminUserService.getUserListByDeptIds(scopeDeptIds)
                : adminUserService.getUserListAll();
        Map<Long, AdminUserDO> dedup = new LinkedHashMap<>();
        for (AdminUserDO user : candidates == null ? List.<AdminUserDO>of() : candidates) {
            if (user == null || user.getId() == null || !USER_STATUS_ENABLE.equals(user.getStatus())) {
                continue;
            }
            dedup.putIfAbsent(user.getId(), user);
        }
        List<AdminUserDO> receivers = new ArrayList<>(dedup.values());
        receivers.sort(Comparator.comparing(AdminUserDO::getId));
        return receivers;
    }

    private List<ForayNoticePublishLogRespVO.FailReason> aggregateFailReasons(List<ForayNoticeReceiverDO> rows) {
        Map<String, Integer> counter = new LinkedHashMap<>();
        for (ForayNoticeReceiverDO row : rows) {
            if (!ForayNoticeReceiverDO.DELIVERY_FAILED.equals(row.getDeliveryStatus())) {
                continue;
            }
            String reason = row.getFailReason() == null || row.getFailReason().isBlank()
                    ? "未记录失败原因" : row.getFailReason();
            counter.merge(reason, 1, Integer::sum);
        }
        List<ForayNoticePublishLogRespVO.FailReason> result = new ArrayList<>(counter.size());
        counter.forEach((reason, count) -> {
            ForayNoticePublishLogRespVO.FailReason item = new ForayNoticePublishLogRespVO.FailReason();
            item.setReason(reason);
            item.setCount(count);
            result.add(item);
        });
        return result;
    }

    private static String joinIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static List<Long> parseIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(trimmed));
            } catch (NumberFormatException ex) {
                log.warn("[parseIds][范围快照({}) 含非法部门编号({})，已忽略]", raw, trimmed);
            }
        }
        return ids;
    }

    }