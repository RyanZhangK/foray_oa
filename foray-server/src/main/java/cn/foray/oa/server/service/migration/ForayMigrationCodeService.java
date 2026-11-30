package cn.foray.oa.server.service.migration;

import cn.foray.oa.module.procurement.ForayProcurementCategoryEnum;
import cn.foray.oa.module.procurement.ForayProcurementCode;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcCodeSeqDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcCodeSeqMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 迁移用的采购编号取号。
 *
 * <p>为什么不直接复用 {@code ForayProcurementServiceImpl}：那是个按 VO 做增删改的业务服务，
 * 迁移需要的只是「沿用同一套编号规则与同一张流水表」。规则本身在
 * {@link ForayProcurementCode} 里，取号的并发安全靠 {@code foray_proc_code_seq} 的行锁，
 * 两边共用同一张表，编号才可能唯一——迁移出的单子和线上新开的单子不会撞号。
 *
 * <p>必须有 {@code REQUIRES_NEW}：迁移器把「落业务行 + 登记映射」包在一个事务里，
 * 行锁要在这个事务内一直持有到提交，否则两个并发迁移会取到同一个号。
 * 这里用 {@code MANDATORY} 的兄弟语义（必须有外层事务）反而更安全，
 * 但为了让迁移命令在没有外层事务时也能复用，选择 {@code REQUIRED}：
 * 有外层事务就加入，没有就自己开一个。
 */
@Service
public class ForayMigrationCodeService {

    @Resource
    private ForayProcCodeSeqMapper codeSeqMapper;

    /**
     * 取下一个采购编号（{@code <赛季>-<分类缩写>-<4 位流水>}）。
     *
     * @param season    赛季（允许带「赛季」后缀）
     * @param category1 一级分类中文名
     * @return 形如 {@code 2027-BZJ-0001} 的编号
     */
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public String nextCode(String season, String category1) {
        String seasonPart = ForayProcurementCode.seasonPart(season);
        String abbr = ForayProcurementCategoryEnum.abbrOf(category1);
        ForayProcCodeSeqDO seq = codeSeqMapper.selectForUpdate(seasonPart, abbr);
        if (seq == null) {
            ForayProcCodeSeqDO created = new ForayProcCodeSeqDO();
            created.setSeason(seasonPart);
            created.setCatAbbr(abbr);
            created.setNextVal(1);
            created.setCreateTime(LocalDateTime.now());
            created.setUpdateTime(LocalDateTime.now());
            codeSeqMapper.insert(created);
            seq = codeSeqMapper.selectForUpdate(seasonPart, abbr);
        }
        int value = seq == null || seq.getNextVal() == null ? 1 : seq.getNextVal();
        codeSeqMapper.increaseNextVal(seasonPart, abbr);
        return ForayProcurementCode.format(season, category1, value);
    }

}