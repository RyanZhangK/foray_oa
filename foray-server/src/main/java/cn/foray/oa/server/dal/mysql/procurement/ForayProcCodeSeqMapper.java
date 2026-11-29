package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcCodeSeqDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 采购编号流水 Mapper。
 *
 * <p>取号靠两句话：先 {@code SELECT ... FOR UPDATE} 锁住 {@code (season, cat_abbr)} 这一行，
 * 再 {@code UPDATE next_val = next_val + 1}。两句话必须与业务写入落在<b>同一个事务</b>里，
 * 否则锁在语句结束时释放，并发下仍会拿到同一个号。
 *
 * <p>为什么不用 {@code AUTO_INCREMENT}：号段是「赛季 + 分类缩写」的笛卡尔组合，
 * 每加一个分类或新赛季就得多一张表，维护成本远高于一张复合主键的流水表。
 */
@Mapper
public interface ForayProcCodeSeqMapper extends BaseMapperX<ForayProcCodeSeqDO> {

    /**
     * 加行锁读取流水行。
     *
     * <p>行不存在时返回 {@code null}——调用方要先插入一条 {@code next_val = 1} 的行，
     * 再重新加锁读。这里不做 upsert：{@code INSERT ... ON DUPLICATE KEY UPDATE} 会拿
     * 隐式锁而不是显式行锁，语义上难以判断「号是不是我自己拿的」。
     *
     * @param season  赛季段（已去「赛季」后缀）
     * @param catAbbr 分类缩写
     * @return 流水行，可能为 {@code null}
     */
    @Select("SELECT season, cat_abbr, next_val, create_time, update_time FROM foray_proc_code_seq "
            + "WHERE season = #{season} AND cat_abbr = #{catAbbr} FOR UPDATE")
    ForayProcCodeSeqDO selectForUpdate(@Param("season") String season, @Param("catAbbr") String catAbbr);

    /**
     * 流水自增。
     *
     * @param season  赛季段
     * @param catAbbr 分类缩写
     * @return 更新行数（应为 1）
     */
    @Update("UPDATE foray_proc_code_seq SET next_val = next_val + 1 WHERE season = #{season} AND cat_abbr = #{catAbbr}")
    int increaseNextVal(@Param("season") String season, @Param("catAbbr") String catAbbr);

}