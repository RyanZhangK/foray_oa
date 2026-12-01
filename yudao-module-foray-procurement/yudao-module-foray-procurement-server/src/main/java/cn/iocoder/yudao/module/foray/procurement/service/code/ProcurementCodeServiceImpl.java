package cn.iocoder.yudao.module.foray.procurement.service.code;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.code.ProcurementCodeSeqMapper;
import cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementCode;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 采购编号 Service 实现类
 *
 * 编号唯一性由两层保证：
 * 1. 流水号表的原子自增（{@code INSERT ... ON DUPLICATE KEY UPDATE current_seq = LAST_INSERT_ID(current_seq + 1)}）；
 * 2. 申请表 {@code application_no} 唯一索引——即使流水号被人为改坏，重号也会在落库时报错而不是覆盖。
 *
 * @author foray
 */
@Service
@Slf4j
public class ProcurementCodeServiceImpl implements ProcurementCodeService {

    @Resource
    private ProcurementCodeSeqMapper codeSeqMapper;

    /**
     * 唯一键冲突时最多重试次数（理论上不会触发，兜底防御）
     */
    private static final int MAX_RETRY = 3;

    @Override
    public String generateApplicationNo(String season, String category1) {
        String seasonPart = ForayProcurementCode.seasonPart(season);
        String abbr = ForayProcurementCode.abbrOf(category1);
        Long tenantId = TenantContextHolder.getTenantId();
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        String creator = loginUserId != null ? String.valueOf(loginUserId) : "system";
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            Long seq = codeSeqMapper.incrementAndGet(seasonPart, abbr, tenantId != null ? tenantId : 0L,
                    creator, LocalDateTime.now());
            if (seq != null && seq > 0) {
                return ForayProcurementCode.format(seasonPart, category1, seq.intValue());
            }
            log.warn("[generateApplicationNo][赛季({}) 分类({}) 第 {} 次取号未返回流水号]", seasonPart, abbr, attempt);
        }
        throw new IllegalStateException("采购编号取号失败：season=" + seasonPart + ", abbr=" + abbr);
    }

}