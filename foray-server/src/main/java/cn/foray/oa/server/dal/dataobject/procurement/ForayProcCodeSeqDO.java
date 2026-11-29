package cn.foray.oa.server.dal.dataobject.procurement;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 采购编号流水 DO（表 {@code foray_proc_code_seq}）。
 *
 * <p>主键是 {@code (season, cat_abbr)} 复合键，所以这里<b>不继承</b> {@code BaseDO}
 * （BaseDO 假定单一自增主键），也不带 {@code deleted}：流水行一旦建出来就不该被逻辑删除，
 * 删掉会让编号回退、历史采购单撞号。
 *
 * <p>取号必须与业务写入同一事务，且按主键 {@code SELECT ... FOR UPDATE}
 * 锁住这一行后再自增；否则并发下两个请求会拿到同一个 {@code next_val}。
 *
 * <p><b>为什么只有 season 标了 {@code @TableId}</b>：MyBatis-Plus 不支持复合主键，
 * 两个 {@code @TableId} 会在启动期直接抛
 * {@code @TableId can't more than one in Class}，Mapper 建不出来。
 * 本表的读写全部走 {@link cn.foray.oa.server.dal.mysql.procurement.ForayProcCodeSeqMapper}
 * 里手写的 {@code @Select}/{@code @Update}（真主键是 {@code (season, cat_abbr)}），
 * 这张表也不会用 MP 的通用 CRUD，所以标注只为满足框架约束，不影响并发取号语义。
 */
@TableName("foray_proc_code_seq")
@Data
public class ForayProcCodeSeqDO {

    /**
     * 赛季段（已去「赛季」后缀），例如 {@code 2027}。
     */
    @TableId(type = IdType.INPUT)
    private String season;

    /**
     * 分类缩写：DJ / BZJ / JGJ / DZ / XC / GJ / QT。
     *
     * <p>真主键的第二个字段，但 MyBatis-Plus 不支持复合主键，故不标 {@code @TableId}。
     */
    private String catAbbr;

    /**
     * 下一个可用流水号，从 1 开始。
     */
    private Integer nextVal;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

}