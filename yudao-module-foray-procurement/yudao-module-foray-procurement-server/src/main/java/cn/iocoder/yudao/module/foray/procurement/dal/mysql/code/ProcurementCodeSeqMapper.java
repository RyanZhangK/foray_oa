package cn.iocoder.yudao.module.foray.procurement.dal.mysql.code;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.code.ProcurementCodeSeqDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 采购编号流水号 Mapper
 *
 * 取号只暴露一条 SQL：{@link #incrementAndGet}。它依赖 MySQL 的 {@code LAST_INSERT_ID(expr)} 语义——
 * 把自增后的值写回当前连接并直接作为结果返回，因此不需要乐观锁重试，也不怕并发：
 * <ul>
 *   <li>行不存在：INSERT 成功后 LAST_INSERT_ID() 即新行的主键，这里用 VALUES/参数显式返回 1；</li>
 *   <li>行存在：ON DUPLICATE KEY UPDATE 把 current_seq + 1 写入 LAST_INSERT_ID，返回自增后的值。</li>
 * </ul>
 * 注意：这里是原生 SQL，MyBatis-Plus 的自动填充不会生效，所以审计字段由参数显式写入。
 *
 * @author foray
 */
@Mapper
public interface ProcurementCodeSeqMapper extends BaseMapperX<ProcurementCodeSeqDO> {

    /**
     * 原子取号：返回本次分配到的新流水号（从 1 开始）
     *
     * <p><b>并发约束</b>：依赖 MySQL 的 {@code INSERT ... ON DUPLICATE KEY UPDATE} 在同一连接内原子执行，
     * 以及 {@code LAST_INSERT_ID()} 在«本连接»上返回本次写入值。因此本方法：
     * <ul>
     *     <li>必须在业务事务内、以同步方式调用（不要包在异步线程 / 批量提交里，连接切换后取值会错）；</li>
     *     <li>不要改成先 SELECT 再 UPDATE 的两步写法（会产生重号）；</li>
     *     <li>{@code application_no} 上的唯一索引是最后一道保险：即使这里出现偏差，插入申请时也会直接失败而不是写入重号。</li>
     * </ul>
     */
    @Select("INSERT INTO foray_procurement_code_seq (season, cat_abbr, current_seq, tenant_id, creator, create_time, updater, update_time, deleted) "
            + "VALUES (#{season}, #{catAbbr}, LAST_INSERT_ID(1), #{tenantId}, #{creator}, #{now}, #{creator}, #{now}, b'0') "
            + "ON DUPLICATE KEY UPDATE current_seq = LAST_INSERT_ID(current_seq + 1), "
            + "updater = #{creator}, update_time = #{now}, deleted = b'0'")
    Long incrementAndGet(@Param("season") String season, @Param("catAbbr") String catAbbr,
                         @Param("tenantId") Long tenantId, @Param("creator") String creator,
                         @Param("now") LocalDateTime now);

}