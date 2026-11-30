package cn.foray.oa.server.service.procurement;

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
 * 采购编号取号：编号唯一性的唯一落点。
 *
 * <p>线上建单和迁移导入都要从这里取号——同一个事务、同一张流水表
 * {@code foray_proc_code_seq}、同一把行锁，编号才可能全局唯一（迁移出的单子和线上新开的单子不会撞号）。
 * 把取号逻辑再抄一份到迁移侧会引入「两边各自维护自增」的撞号风险，所以收敛到这里。
 *
 * <p>并发安全：行不存在时先插一条 {@code next_val = 1}，再重新加锁读；插入与读取都在同一事务里，
 * 并发首个请求谁先拿到锁谁建行，另一个会成为 {@code INSERT} 的唯一键冲突并重新读到已提交的行
 * （InnoDB 默认 REPEATABLE READ 下第二次 {@code SELECT FOR UPDATE} 会看到最新提交，因此自增安全）。
 */
@Service
public class ForayProcurementCodeGenerator {

    @Resource
    private ForayProcCodeSeqMapper codeSeqMapper;

    /**
     * 取下一个采购编号（{@code <赛季>-<分类缩写>-<4 位流水>}）。
     *
     * <p>事务传播用 {@code REQUIRED}：调用方（建单 / 迁移的单条旧记录）已经把业务行包在自己的事务里，
     * 取号要加入那个事务才能保证「行锁持有到提交」；没有外层事务时也能独立取号。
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