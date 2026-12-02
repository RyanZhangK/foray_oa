package cn.iocoder.yudao.module.foray.procurement.dal.mysql.code;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.code.ProcurementCodeSeqDO;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 采购编号流水号 Mapper
 *
 * 取号对外只有 {@link #incrementAndGet}，内部固定三步：确保行存在 → 原子自增 → 取回。
 * 依赖 MySQL 的 {@code LAST_INSERT_ID(expr)}：它把 expr 写进「当前连接」并作为下次
 * {@code LAST_INSERT_ID()} 的返回，因此不需要乐观锁重试，也不怕并发。
 *
 * <p><b>为什么不能一步到位</b>（三条弯路，均已踩过并按此结论定稿）：
 * <ol>
 *   <li><b>整条 {@code INSERT ... ON DUPLICATE KEY UPDATE} 塞进 {@code @Select}</b>：
 *       {@code selectOne} 拿到的是 JDBC 更新计数，映射成 {@code Long} 是 {@code null}，
 *       表现为「新建采购申请 500 / 取号失败」。</li>
 *   <li><b>{@code @Insert} 成功后读 {@code LAST_INSERT_ID()}</b>：INSERT 分支里 MySQL 会把
 *       {@code LAST_INSERT_ID()} 改成<b>新行的自增主键</b>，覆盖掉 VALUES 里写的 1；
 *       自增主键随历史插入增长，于是第一次取号可能返回 12 之类的值，编号与创建顺序错乱。</li>
 *   <li><b>把 {@code ON DUPLICATE KEY UPDATE} 交给拦截器解析</b>：JSqlParser 5.4 的
 *       {@code processInsert} 只认标准 INSERT，遇到方言直接抛 {@code UnsupportedOperationException}。</li>
 * </ol>
 *
 * <p><b>定稿做法</b>：先用 {@code INSERT IGNORE} 保证行存在（已存在则什么都不改，绝不重置序号），
 * 再用<b>纯 UPDATE</b> 自增——只有 UPDATE 分支才会稳定地把 {@code LAST_INSERT_ID()} 设为本次新值。
 *
 * <p><b>必须 {@link InterceptorIgnore}</b>：TenantLineInnerInterceptor 与 DataPermissionInterceptor
 * 会用 JSqlParser 重写语句。表本身带 {@code tenant_id} 且取号显式传入 tenantId，绕过这两个插件语义更清晰。
 *
 * <p><b>并发约束</b>：三步必须落在同一事务、同一连接上（调用方
 * {@code ProcurementApplicationServiceImpl#createApplication} 已带 {@code @Transactional}），
 * 不要包进异步线程；{@code application_no} 上的唯一索引是最后一道保险。
 *
 * @author foray
 */
@Mapper
public interface ProcurementCodeSeqMapper extends BaseMapperX<ProcurementCodeSeqDO> {

    /**
     * 原子取号：返回本次分配到的新流水号（从 1 开始，单调递增）
     */
    default Long incrementAndGet(String season, String catAbbr, Long tenantId,
                                 String creator, LocalDateTime now) {
        ensureRowExists(season, catAbbr, tenantId, creator, now);
        bumpSeq(season, catAbbr, tenantId, creator, now);
        return selectLastGeneratedSeq();
    }

    /**
     * 保证 {@code (season, cat_abbr, tenant_id)} 这一行存在。
     *
     * <p>{@code INSERT IGNORE} 命中唯一键时只跳过、不改数据，因此重复调用不会把
     * 已经涨上去的 {@code current_seq} 重置回 0。
     */
    @InterceptorIgnore(tenantLine = "true", dataPermission = "true")
    @Insert("INSERT IGNORE INTO foray_procurement_code_seq "
            + "(season, cat_abbr, current_seq, tenant_id, creator, create_time, updater, update_time, deleted) "
            + "VALUES (#{season}, #{catAbbr}, 0, #{tenantId}, #{creator}, #{now}, #{creator}, #{now}, 0)")
    int ensureRowExists(@Param("season") String season, @Param("catAbbr") String catAbbr,
                        @Param("tenantId") Long tenantId, @Param("creator") String creator,
                        @Param("now") LocalDateTime now);

    /**
     * 原子自增：把新流水号同时写进行内的 {@code current_seq} 与本连接的 {@code LAST_INSERT_ID()}。
     *
     * <p>同时把 {@code deleted} 拨回 0——若该行曾被逻辑删除，取号必须让它重新可见，否则
     * {@code LAST_INSERT_ID()} 有效而表行不可用。
     */
    @InterceptorIgnore(tenantLine = "true", dataPermission = "true")
    @Update("UPDATE foray_procurement_code_seq "
            + "SET current_seq = LAST_INSERT_ID(current_seq + 1), updater = #{creator}, "
            + "    update_time = #{now}, deleted = 0 "
            + "WHERE season = #{season} AND cat_abbr = #{catAbbr} AND tenant_id = #{tenantId}")
    int bumpSeq(@Param("season") String season, @Param("catAbbr") String catAbbr,
                @Param("tenantId") Long tenantId, @Param("creator") String creator,
                @Param("now") LocalDateTime now);

    /**
     * 取回本次连接上 {@link #bumpSeq} 写进去的流水号。
     */
    @InterceptorIgnore(tenantLine = "true", dataPermission = "true")
    @Select("SELECT LAST_INSERT_ID()")
    Long selectLastGeneratedSeq();

}