package cn.foray.oa.server.dal.dataobject.notice;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 通知（一条发布记录）。
 *
 * <p>「通知」与「投递」分成两张表：通知是内容，投递是「谁收到了、什么时候读的」。
 * 一张表塞不下 N 个收件人，而收件人维度恰恰是未读数、已读时间、送达失败的落点。
 */
@TableName("foray_notice")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayNoticeDO extends BaseDO {

    /** 范围：全队。 */
    public static final Integer SCOPE_ALL = 1;
    /** 范围：按组。 */
    public static final Integer SCOPE_DEPT = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String content;

    /**
     * 范围类型：{@link #SCOPE_ALL} / {@link #SCOPE_DEPT}。
     */
    private Integer scopeType;

    /**
     * 发布时选定的组编号，逗号分隔（仅 {@link #SCOPE_DEPT} 时有值）。
     *
     * <p>存快照而不是后续 join 部门树：组后来改名、改绑部门都不应该改变「当时发给了谁」。
     */
    private String scopeDeptIds;

    private Long publisherId;

    private LocalDateTime publishTime;

    /**
     * 是否已撤销。撤销后不再出现在「我的通知」里，但投递与已读记录保留。
     */
    private Boolean revoked;

}