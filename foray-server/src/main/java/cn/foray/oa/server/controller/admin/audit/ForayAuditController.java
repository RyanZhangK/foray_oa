package cn.foray.oa.server.controller.admin.audit;

import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogPageReqVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogRespVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditRestoreRespVO;
import cn.foray.oa.server.service.audit.ForayAuditService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 操作审计。
 *
 * <p>权限码 {@code foray:admin:audit} 同时管「看日志」和「点恢复」：
 * 恢复本质是「按审计记录改写业务数据」，比只读危险得多，但把它拆成两个码会让
 * 管理中心多出一个只有两类人能看见的开关；当前运营规模下（站长/维护员/组长）
 * 用同一个码、在页面上对非白名单动作禁用按钮更实际。若以后要收紧，
 * 加 {@code foray:admin:audit:restore} 并替换 {@link #restore} 上的注解即可。
 */
@Tag(name = "管理后台 - Foray 操作审计")
@RestController
@RequestMapping("/foray/audit")
@Validated
public class ForayAuditController {

    @Resource
    private ForayAuditService auditService;

    @GetMapping("/page")
    @Operation(summary = "审计日志分页", description = "按动作 / 目标类型 / 操作者 / 时间过滤，倒序")
    @PreAuthorize("@ss.hasPermission('foray:admin:audit')")
    public CommonResult<PageResult<ForayAuditLogRespVO>> getAuditLogPage(@Valid ForayAuditLogPageReqVO reqVO) {
        return success(auditService.getAuditLogPage(reqVO));
    }

    @PostMapping("/restore")
    @Operation(summary = "按审计记录恢复",
            description = "只支持 procurement.leader_approval / task.exec_status / preference.update；其它动作返回 1100010002")
    @Parameter(name = "id", description = "审计日志编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('foray:admin:audit')")
    public CommonResult<ForayAuditRestoreRespVO> restore(@RequestParam("id") Long id) {
        return success(auditService.restore(id));
    }

}