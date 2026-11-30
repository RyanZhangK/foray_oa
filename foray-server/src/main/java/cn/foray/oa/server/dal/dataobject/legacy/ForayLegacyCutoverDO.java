package cn.foray.oa.server.dal.dataobject.legacy;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 旧门户切流台账 DO（表 {@code foray_legacy_cutover}）。
 *
 * <p>plan.md 阶段 5 的出口条件是「无人回旧门户」。这句话只能靠「把某人切成只读、
 * 然后观察他有没有回来」来验证，所以需要一张表记下谁被切过、切之前是什么状态。
 *
 * <p>这张表是<strong>只追加</strong>的：每次改动插一行新记录，不就地覆盖。
 * 当前状态 = 该 {@code userId} 的最新一行（按 id 倒序）。
 * 这样做的好处是反悔时能顺着历史往回找，代价是要多查一次「最新一行」。
 *
 * <p>{@link #prevCutover} 首条记录为 {@code null}——那是「从来没切过」的意思，
 * 与「上次是 false」不同：前者说明这个人还没进过试行名单。
 */
@TableName("foray_legacy_cutover")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayLegacyCutoverDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 新系统里的用户编号（system_users.id）。
     *
     * <p>刻意存 foray 侧的用户编号而不是 username：old portal 只认编号，
     * 改用户名不会让台账失效。
     */
    private Long userId;

    /**
     * 是否已切：{@code true} 表示该用户在旧门户应只读。
     */
    private Boolean cutover;

    /**
     * 上一次的状态；首条记录为 null。
     */
    private Boolean prevCutover;

    /**
     * 切流批次号，如 {@code rel-1}。反悔演练按它定位要回退的那一批。
     */
    private String batchNo;

    /**
     * 人写的说明：为什么切、为什么退。
     */
    private String note;
}