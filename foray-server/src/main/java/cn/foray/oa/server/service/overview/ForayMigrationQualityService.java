package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationQualityRespVO;

/**
 * 数据质量 Service：按 {@code docs/stage0-field-mapping.md} §5 的七条口径出清单。
 *
 * <p>这七条不是随便凑的：每一条都对应旧 Base 里真实出现过的一类脏数据
 * （缺负责人、缺日期、状态与验收互相矛盾、结束早于开始、关联失效、附件没重传、考勤周时长越界）。
 * 口径集中在这里而不是散落到各业务查询里，是为了让「质量页看到的数字」
 * 与「迁移前算的校验和」用的是同一套判定。
 *
 * <p>全部只读，不提供写接口：修数据要么重跑迁移、要么走业务接口，
 * 质量接口只负责指出问题在哪里。
 */
public interface ForayMigrationQualityService {

    /**
     * 全量口径（维护员视角）：可见全部组。
     */
    ForayMigrationQualityRespVO getQuality();

    /**
     * 按可见组口径统计；{@code visibleDeptIds} 为 {@code null} 表示全部组可见。
     *
     * <p>为什么需要这个重载：组长打开质量提示时只该看到本组的问题，
     * 但迁移账本（issue 表）本身没有组维度，只有「数据类」的七条检查能按组过滤。
     */
    ForayMigrationQualityRespVO getQuality(java.util.List<Long> visibleDeptIds);

}