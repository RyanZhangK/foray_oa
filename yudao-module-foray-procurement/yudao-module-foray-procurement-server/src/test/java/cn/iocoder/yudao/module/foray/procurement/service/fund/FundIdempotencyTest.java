package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundIdempotencyDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundIdempotencyMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundLedgerMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundQueryMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundVoucherMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 资金幂等守卫与财务写身份的单测（真实实现方法，mock mapper 与权限 API）。
 */
@ExtendWith(MockitoExtension.class)
class FundIdempotencyTest {

    private static final Long USER_ID = 7L;

    @Mock private PermissionApi permissionApi;
    @Mock private AdminUserApi adminUserApi;
    @Mock private DeptApi deptApi;
    @Mock private FundQueryMapper queryMapper;
    @Mock private FundIdempotencyMapper idempotencyMapper;
    @Mock private FundLedgerMapper ledgerMapper;
    @Mock private FundVoucherMapper voucherMapper;

    @InjectMocks
    private FundSupport support;

    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        security = Mockito.mockStatic(SecurityFrameworkUtils.class);
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
    }

    @AfterEach
    void tearDown() {
        security.close();
    }

    @Test
    void same_key_and_payload_replays_stored_result_without_rerunning_action() {
        AtomicReference<FundIdempotencyDO> stored = new AtomicReference<>();
        doAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return 1;
        }).when(idempotencyMapper).insert(any(FundIdempotencyDO.class));
        when(idempotencyMapper.updateById(any(FundIdempotencyDO.class))).thenReturn(1);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("amount", "10.00");
        int[] actionRuns = {0};
        Map<String, Object> first = support.execute("REFUND_CREATE", "key-1", payload, "REFUND",
                id -> Map.of("id", id), v -> ((Number) v.get("id")).longValue(), () -> {
                    actionRuns[0]++;
                    return new LinkedHashMap<>(Map.of("id", 5L));
                });
        assertEquals(5L, first.get("id"));
        assertEquals(1, actionRuns[0]);
        assertEquals(5L, stored.get().getResultId());
        assertEquals("REFUND", stored.get().getResultType());

        // 重放：唯一键冲突，读到同摘要、已有 resultId 的记录，走 replay 而不是 action
        doThrow(new DuplicateKeyException("dup")).when(idempotencyMapper).insert(any(FundIdempotencyDO.class));
        when(idempotencyMapper.selectOne(any())).thenReturn(stored.get());
        Map<String, Object> second = support.execute("REFUND_CREATE", "key-1", payload, "REFUND",
                id -> Map.of("id", id, "replayed", true), v -> ((Number) v.get("id")).longValue(), () -> {
                    actionRuns[0]++;
                    return new LinkedHashMap<>(Map.of("id", 99L));
                });
        assertEquals(5L, second.get("id"));
        assertEquals(true, second.get("replayed"));
        assertEquals(1, actionRuns[0], "重放不得再次执行业务动作");
    }

    @Test
    void same_key_different_payload_is_rejected_as_conflict() {
        FundIdempotencyDO existing = FundIdempotencyDO.builder()
                .operatorId(USER_ID).bizDomain("REFUND_CREATE").requestKey("key-1")
                .requestHash("other-hash").resultType("REFUND").resultId(5L).build();
        doThrow(new DuplicateKeyException("dup")).when(idempotencyMapper).insert(any(FundIdempotencyDO.class));
        when(idempotencyMapper.selectOne(any())).thenReturn(existing);

        ServiceException ex = assertThrows(ServiceException.class, () -> support.execute(
                "REFUND_CREATE", "key-1", Map.of("amount", "10.00"), "REFUND",
                id -> Map.of("id", id), v -> ((Number) v.get("id")).longValue(),
                () -> new LinkedHashMap<>(Map.of("id", 1L))));
        assertEquals(ErrorCodeConstants.FUND_IDEMPOTENCY_CONFLICT.getCode(), ex.getCode());
    }

    @Test
    void in_flight_request_is_rejected_until_first_commits_result() {
        FundIdempotencyDO existing = FundIdempotencyDO.builder()
                .operatorId(USER_ID).bizDomain("D").requestKey("key-2")
                .requestHash(FundSupport.hash(Map.of("domain", "D", "operator", USER_ID, "payload", Map.of("a", 1))))
                .build();
        doThrow(new DuplicateKeyException("dup")).when(idempotencyMapper).insert(any(FundIdempotencyDO.class));
        when(idempotencyMapper.selectOne(any())).thenReturn(existing);

        ServiceException ex = assertThrows(ServiceException.class, () -> support.execute(
                "D", "key-2", Map.of("a", 1), "T", id -> null, v -> null, () -> null));
        assertEquals(ErrorCodeConstants.FUND_IDEMPOTENCY_IN_PROGRESS.getCode(), ex.getCode());
    }

    @Test
    void missing_or_malformed_key_is_rejected() {
        ServiceException missing = assertThrows(ServiceException.class, () -> support.execute(
                "D", " ", Map.of("a", 1), "T", id -> null, v -> null, () -> null));
        assertEquals(ErrorCodeConstants.FUND_IDEMPOTENCY_KEY_REQUIRED.getCode(), missing.getCode());
        ServiceException bad = assertThrows(ServiceException.class, () -> support.execute(
                "D", "bad key!", Map.of("a", 1), "T", id -> null, v -> null, () -> null));
        assertEquals(ErrorCodeConstants.FUND_PARAM_INVALID.getCode(), bad.getCode());
    }

    @Test
    void real_finance_role_and_read_only_finance_scope_are_independent() {
        when(permissionApi.hasAnyRoles(USER_ID, FundConstants.ROLE_CODE_FINANCE))
                .thenReturn(CommonResult.success(true));
        when(permissionApi.hasAnyPermissions(USER_ID, FundConstants.PERM_STATS_QUERY))
                .thenReturn(CommonResult.success(false));
        when(permissionApi.hasAnyPermissions(USER_ID, FundConstants.PERM_LEDGER_QUERY))
                .thenReturn(CommonResult.success(false));

        assertTrue(support.realFinance(USER_ID), "角色 25701 是真实财务身份");
        assertEquals(false, support.allFinance(USER_ID), "无统计/台账读码不得获得 allFinance");
    }

    @Test
    void read_only_finance_scope_does_not_grant_finance_write_identity() {
        when(permissionApi.hasAnyPermissions(USER_ID, FundConstants.PERM_STATS_QUERY))
                .thenReturn(CommonResult.success(true));
        assertTrue(support.allFinance(USER_ID));
        when(permissionApi.hasAnyRoles(USER_ID, FundConstants.ROLE_CODE_FINANCE))
                .thenReturn(CommonResult.success(false));
        assertEquals(false, support.realFinance(USER_ID), "读码不得替代财务写身份（25701）");
    }
}
