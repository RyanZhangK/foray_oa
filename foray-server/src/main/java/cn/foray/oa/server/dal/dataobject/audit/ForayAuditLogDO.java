package cn.foray.oa.server.dal.dataobject.audit;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 操作审计日志。
 *
 * <p>只追加、不修改、不删除（{@code revoke} 之类也不做）：审计表的可信度来自
 * 「写过的东西不会被改」，一旦允许编辑，「谁改的」这个问题就永远回答不了。
 *
 * <p>没有 {@code update_time} / {@code updater} 的业务含义，但为了和 {@link BaseDO}
 * 的公共列对齐还是留着——真去改一行审计会同时改掉 updater，反而留下痕迹。
 *
 * <p>{@code create_time} 由 {@link BaseDO} 提供（MyBatis-Plus 自动填充），
 * 这里<b>不再重复声明</b>：重复声明会遮蔽父类字段，导致自动填充的值读不到。
 */
@TableName("foray_audit_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAuditLogDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 动作标识，格式 {@code <域>.<动作>}，例如 {@code procurement.leader_approval}、
     * {@code notice.publish}、{@code preference.update}。
     * 支持恢复的动作必须与 {@code ForayAuditService} 里的白名单字符串完全一致。
     */
    private String action;

    /**
     * 目标类型，例如 {@code procurement}、{@code notice}、{@code user_preference}。
     */
    private String targetType;

    /**
     * 目标主键。可为空（例如批量动作没有单一目标）。
     */
    private Long targetId;

    /**
     * 变更前快照（JSON 文本），新建类动作为空。
     */
    private String beforeJson;

    /**
     * 变更后快照（JSON 文本），删除类动作为空。
     */
    private String afterJson;

    private Long operatorId;

    /**
     * 操作者名称快照。刻意冗余：审计记录要能在用户改名、停用之后仍然读得懂。
     */
    private String operatorName;

    private String ip;

}