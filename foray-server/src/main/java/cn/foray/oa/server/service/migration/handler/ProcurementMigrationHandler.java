package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.module.procurement.ForayProcurementAmount;
import cn.foray.oa.module.procurement.ForayProcurementCategoryEnum;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import cn.foray.oa.server.service.procurement.ForayProcurementCodeGenerator;
import cn.foray.oa.server.service.migration.LegacyLookup;
import cn.foray.oa.server.service.migration.MigrationContext;
import cn.foray.oa.server.service.migration.MigrationTableHandler;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import cn.foray.oa.server.service.support.ForayGroupResolver;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * procurement → foray_procurement（外加 foray_procurement_group）。
 *
 * <p>金额是这张表唯一的硬账（docs/stage0-field-mapping.md §2.8）：
 * <ul>
 *   <li>新库 {@code total_price} 由服务端算 = {@code unit_price * quantity}，前端传什么都会被覆盖；</li>
 *   <li>旧表里总价常常被手改过（谈判价、拆分付款），迁移时<b>不沿用旧总价</b>，
 *       而是用单价×数量重算，并记 {@code amount_mismatch} 把「旧值 → 新值」写进人工清单；</li>
 *   <li>这样金额守恒校验（Σ 旧单价×数量 = Σ 新总价）才成立，对不上就是真有数据问题。</li>
 * </ul>
 *
 * <p>采购编号 {@code code} 不迁移：它是新系统的取号结果（{@code <赛季>-<分类缩写>-<流水>}），
 * 沿用旧编号会让 {@code foray_proc_code_seq} 与已有数据打架。旧编号保留在 issue 明细里可查。
 */
@Slf4j
@Component
public class ProcurementMigrationHandler implements MigrationTableHandler {

    @Resource
    private ForayProcurementMapper procurementMapper;

    @Resource
    private ForayProcurementGroupMapper procurementGroupMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private LegacyLookup legacyLookup;

    @Resource
    private ForayGroupResolver groupResolver;

    @Resource
    private ForayProcurementCodeGenerator codeGenerator;

    @Override
    public LegacyTable table() {
        return LegacyTable.PROCUREMENT;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String name = reader.text(record, "name");
        String season = reader.text(record, "season");
        if (name == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "采购单名称为空，无法落库");
            ctx.countDropped();
            return null;
        }

        ForayProcurementDO existing = legacyLookup.findProcurementByNameAndSeason(name, season);
        if (existing != null) {
            syncGroups(existing.getId(), record, ctx);
            ctx.countReused();
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        String category1 = reader.text(record, "category1");
        if (category1 == null || ForayProcurementCategoryEnum.of(category1) == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "一级分类「" + category1 + "」不在七个可选分类里，已按「其他」迁移");
            category1 = ForayProcurementCategoryEnum.OTHER.getName();
        }

        BigDecimal quantity = reader.decimal(record, "quantity");
        if (quantity == null) {
            quantity = BigDecimal.ONE;
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(), "数量为空，已按 1 迁移");
        }
        BigDecimal unitPrice = reader.decimal(record, "unit_price");
        BigDecimal totalPrice;
        try {
            totalPrice = computeTotal(unitPrice, quantity);
        } catch (IllegalArgumentException ex) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.AMOUNT_MISMATCH.getCode(),
                    "金额不合法（" + ex.getMessage() + "），总价按空落库，请人工核对单价与数量");
            totalPrice = null;
        }

        BigDecimal legacyTotal = reader.decimal(record, "total_price");
        if (legacyTotal != null && totalPrice != null && legacyTotal.compareTo(totalPrice) != 0) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.AMOUNT_MISMATCH.getCode(),
                    "旧总价 " + legacyTotal + " 与单价×数量 " + totalPrice + " 不一致，已按重算值迁移");
        }

        ForayProcurementDO row = new ForayProcurementDO();
        row.setName(name);
        row.setSeason(season);
        row.setCategory1(category1);
        row.setCategory2(reader.text(record, "category2"));
        row.setQuantity(quantity);
        row.setUnitPrice(unitPrice);
        row.setTotalPrice(totalPrice);
        row.setPurpose(reader.text(record, "purpose"));
        row.setPurchaseLink(reader.text(record, "purchase_link"));
        row.setPurchaseDate(reader.date(record, "purchase_date"));
        // 编号必须现取：code 是 NOT NULL 且由取号服务生成，沿用旧号会与 foray_proc_code_seq 打架
        row.setCode(codeGenerator.nextCode(season, category1));
        row.setLeaderApproval(reader.bool(record, "leader_approval"));
        row.setPurchased(reader.bool(record, "purchased"));
        row.setInvoiceDone(reader.bool(record, "invoice_done"));

        String legacyCode = reader.text(record, "code");
        if (legacyCode != null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.OTHER.getCode(),
                    "旧采购编号「" + legacyCode + "」未沿用，新编号由取号服务生成");
        }

        // 只在插入时写来源列：复用分支（断点重跑命中的已有行）绝不能覆盖它，
        // 否则一条本来是新系统里手填的记录，会因为名字碰巧相同被改写成「迁移来的」。
        // 这个方向必须单向：来源是历史事实，只能由第一次写入时确定。
        row.setLegacyId(record.getRecordId());
        procurementMapper.insert(row);
        ctx.countInserted();
        syncGroups(row.getId(), record, ctx);
        return row.getId();
    }

    /**
     * 采购单归属组：旧表是多选组名，新表落子表。
     */
    private void syncGroups(Long procurementId, LegacyRecord record, MigrationContext ctx) {
        List<Long> deptIds = groupResolver.resolveDeptIds(reader.allTexts(record.cell("group")));
        procurementGroupMapper.deleteByProcurementId(procurementId);
        for (Long deptId : deptIds) {
            ForayProcurementGroupDO group = new ForayProcurementGroupDO();
            group.setProcurementId(procurementId);
            group.setDeptId(deptId);
            procurementGroupMapper.insert(group);
        }
    }

    /**
     * 总价 = 单价 × 数量，保留两位小数；单价为空时总价留空（还没询价）。
     *
     * <p>复用 {@link ForayProcurementAmount#total(BigDecimal, BigDecimal)} 的完整口径：把
     * 负值 / 溢出也一起挡掉，与采购服务端（{@code ForayProcurementServiceImpl}）保持一致，
     * 不再是「迁移一套非法校验、线上另一套」的两套口径。脏数据抛出的
     * {@link IllegalArgumentException} 由 {@link #migrate} 捕获并记 amount_mismatch，不整单中断。
     */
    public static BigDecimal computeTotal(BigDecimal unitPrice, BigDecimal quantity) {
        return ForayProcurementAmount.total(unitPrice, quantity);
    }

}