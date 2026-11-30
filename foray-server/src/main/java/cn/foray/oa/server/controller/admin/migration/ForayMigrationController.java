package cn.foray.oa.server.controller.admin.migration;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationIssueRespVO;
import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationQualityRespVO;
import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationReportRespVO;
import cn.foray.oa.server.controller.admin.migration.vo.ForayReleaseGateRespVO;
import cn.foray.oa.server.service.overview.ForayMigrationQualityService;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.foray.oa.server.service.overview.ForayMigrationReportService;
import cn.foray.oa.server.service.overview.ForayReleaseGateService;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import cn.foray.oa.server.service.migration.ForayMigrationIssueService;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.MIGRATION_RESOLVE_NOTE_REQUIRED;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * Foray 迁移接口：数据质量清单 + 迁移报告。
 *
 * <p>权限码用 {@code foray:migration:query}，<b>不</b>复用 {@code foray:task:query}：
 * 这两个接口会暴露旧数据的人员待确认清单与金额差异，属于运维/管理视角的数据。
 * 当前只授给 foray_admin 与 foray_maintainer（见 {@code ForayGroupMappingServiceImpl} 的
 * {@code MIGRATION_PERMISSIONS} 授予逻辑）。
 *
 * <p>两个接口都纯读：迁移执行靠命令行入口（{@code --foray.migration.run=true}），
 * 不在 HTTP 上开「点一下就跑迁移」的口子——迁移会写库，一旦暴露成按钮，
 * 误点代价远大于省下的那点运维成本。
 */
@Tag(name = "管理后台 - Foray 迁移")
@RestController
@RequestMapping("/foray/migration")
public class ForayMigrationController {

    @Resource
    private ForayMigrationQualityService qualityService;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private ForayMigrationReportService reportService;

    @Resource
    private ForayReleaseGateService releaseGateService;

    @Resource
    private ForayMigrationIssueService issueService;

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    @GetMapping("/quality")
    @Operation(summary = "获得数据质量清单（七条口径 + 未解决条目分组）")
    @PreAuthorize("@ss.hasPermission('foray:migration:query')")
    public CommonResult<ForayMigrationQualityRespVO> getQuality() {
        // 七条口径里有五条带组维度（缺负责组 / 状态与验收不一致 / 结束早于开始 / 失效关联 / 考勤越界），
        // 必须按登录人的可见组收窄：维护员看到全队，其他人（当前只有站长）同理，但口径代码不假设这一点
        var scope = dataScopeHelper.resolve(SecurityFrameworkUtils.getLoginUserId());
        List<Long> visible = scope.isAllGroups()
                ? null
                : new ArrayList<>(dataScopeHelper.viewableDeptIds(scope));
        return success(qualityService.getQuality(visible));
    }

    @GetMapping("/report")
    @Operation(summary = "获得迁移报告（最近批次或指定批次的表级计数与校验结论）")
    @Parameter(name = "batchNo", description = "批次号；不传取最近一个批次", example = "2026-w1-0001")
    @PreAuthorize("@ss.hasPermission('foray:migration:query')")
    public CommonResult<ForayMigrationReportRespVO> getReport(
            @RequestParam(value = "batchNo", required = false) String batchNo) {
        if (batchNo == null || batchNo.isBlank()) {
            return success(reportService.getLatestReport());
        }
        return success(reportService.getReport(batchNo.trim()));
    }

    @GetMapping("/gate")
    @Operation(summary = "获得上线准入检查（能不能切流，逐项可数）")
    @PreAuthorize("@ss.hasPermission('foray:migration:query')")
    public CommonResult<ForayReleaseGateRespVO> getReleaseGate() {
        // 只读：准入判断不该有副作用，也不提供「一键放行」——
        // 放行的方式是把剩下的条目签认掉，而不是把它标成通过。
        return success(releaseGateService.getGate());
    }

    @GetMapping("/issue/list")
    @Operation(summary = "获得仍未解决的迁移条目明细（供逐条签认）")
    @PreAuthorize("@ss.hasPermission('foray:migration:query')")
    public CommonResult<List<ForayMigrationIssueRespVO>> listIssues() {
        List<ForayMigrationIssueRespVO> rows = issueMapper.selectUnresolvedList().stream().map(issue -> {
            ForayMigrationIssueRespVO vo = new ForayMigrationIssueRespVO();
            vo.setId(issue.getId());
            vo.setLegacyTable(issue.getLegacyTable());
            vo.setLegacyId(issue.getLegacyId());
            vo.setKind(issue.getKind());
            vo.setDetail(issue.getDetail());
            vo.setTargetTable(issue.getTargetTable());
            vo.setTargetId(issue.getTargetId());
            vo.setBatchNo(issue.getBatchNo());
            return vo;
        }).toList();
        return success(rows);
    }

    @PutMapping("/issue/resolve")
    @Operation(summary = "签认一条迁移条目并写下处理说明")
    @Parameter(name = "id", description = "条目编号", required = true, example = "118")
    @Parameter(name = "note", description = "处理说明（必填：签认要有据可查）", required = true)
    @PreAuthorize("@ss.hasPermission('foray:migration:resolve')")
    public CommonResult<Boolean> resolveIssue(@RequestParam("id") Long id, @RequestParam("note") String note) {
        // 签认是不可撤销的动作（会把条目从收口清单里划掉），因此单独一个权限码：
        // 能看质量页的人不一定有权替全队签字。
        if (note == null || note.isBlank()) {
            // 用业务错误码而不是 IllegalArgumentException：后者会落到全局兜底
            // 变成「500 系统异常」，前端无法区分「你填漏了」和「服务器坏了」。
            throw new ServiceException(MIGRATION_RESOLVE_NOTE_REQUIRED);
        }
        issueService.resolve(id, note.trim());
        return success(true);
    }

}