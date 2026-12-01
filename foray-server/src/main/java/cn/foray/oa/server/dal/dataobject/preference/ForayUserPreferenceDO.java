package cn.foray.oa.server.dal.dataobject.preference;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户个性化偏好（每用户一行）。
 *
 * <p>为什么不用 yudao 自带的 {@code sys_user_preference}：那张表是
 * {@code (user_id, type, value)} 的 key-value 形态，一行一个偏好，删掉一个偏好就是删一行；
 * 而前端的主题/密度/动效/工作台布局/通知开关是<b>一起读、一起写</b>的一组，
 * 一行五列读一次就够，也让「这个人有没有配过」变成一个可判定的存在性判断。
 * 这里不引入 tenant_id（与其它 foray_* 业务表一致，见 application.yaml 的 ignore-tables）。
 */
@TableName("foray_user_preference")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayUserPreferenceDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户编号，唯一（{@code uk_foray_user_preference_user}）。
     */
    private Long userId;

    /**
     * 主题：{@code dark} / {@code light}。
     */
    private String theme;

    /**
     * 信息密度：{@code comfortable} / {@code compact}。
     */
    private String density;

    /**
     * 动效：{@code full}（全量）/ {@code reduced}（弱化，含 prefers-reduced-motion）。
     */
    private String motion;

    /**
     * 工作台布局（JSON 文本，前端自己的结构，服务端不解析）。
     */
    private String workbenchLayout;

    /**
     * 通知偏好（JSON 文本，服务端不解析；本期只做存储，不参与投递判断）。
     */
    private String noticePrefs;

}