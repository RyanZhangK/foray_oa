package cn.iocoder.yudao.module.foray.procurement.service.code;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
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

    /**
     * 单组织部署下取号固定使用的租户占位值。
     *
     * <p>本系统 {@code yudao.tenant.enable=false}，{@code TenantContextHolder} 恒为 null，
     * 历史上取号曾回落到 0 而业务表却是 1，造成同一套数据里两套租户编号。
     * 这里固定为 0 并保持不再读取上下文，保证取号行永远只有一行。
     */
    private static final Long SINGLE_TENANT_ID = 0L;

    @Override
    public String generateApplicationNo(String season, String category1) {
        String seasonPart = ForayProcurementCode.seasonPart(season);
        String abbr = ForayProcurementCode.abbrOf(category1);
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        String creator = loginUserId != null ? String.valueOf(loginUserId) : "system";
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            // 单组织部署，不参与租户语义：固定 0，避免 tenant_id 在历史数据里 0/1 分裂导致取号错行
            Long seq = codeSeqMapper.incrementAndGet(seasonPart, abbr, SINGLE_TENANT_ID,
                    creator, LocalDateTime.now());
            if (seq != null && seq > 0) {
                return ForayProcurementCode.format(seasonPart, category1, seq.intValue());
            }
            log.warn("[generateApplicationNo][赛季({}) 分类({}) 第 {} 次取号未返回流水号]", seasonPart, abbr, attempt);
        }
        throw new IllegalStateException("采购编号取号失败：season=" + seasonPart + ", abbr=" + abbr);
    }

}