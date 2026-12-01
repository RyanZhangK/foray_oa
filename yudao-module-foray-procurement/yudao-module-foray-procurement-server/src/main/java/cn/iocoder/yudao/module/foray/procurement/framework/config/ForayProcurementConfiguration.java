package cn.iocoder.yudao.module.foray.procurement.framework.config;

import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.ProcurementApplicationController;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.ProcurementInvoiceController;
import cn.iocoder.yudao.module.foray.procurement.listener.ProcurementProcessStatusListener;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementApplicationService;
import cn.iocoder.yudao.module.foray.procurement.service.invoice.ProcurementInvoiceService;
import cn.iocoder.yudao.module.foray.procurement.service.item.ProcurementItemService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.ComponentScan;

/**
 * Foray 采购模块的自动配置。
 *
 * <p>通过 META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 注册。
 * 本模块的 Bean 分布在 controller / service / dal / listener 四个包内，统一用 {@link ComponentScan} 按包扫描，
 * 避免每新增一个 Service 都要改这里。
 *
 * <p>对外依赖（均由其它 module 的 @AutoConfiguration 提供，本模块只依赖其 -api）：
 * <ul>
 *     <li>{@code BpmProcessInstanceApi}：发起 / 取消流程实例（yudao-module-bpm-api）；</li>
 *     <li>{@code FileApi}：发票文件上传 / 读取（yudao-module-infra-api）；</li>
 *     <li>{@code DeptApi} / {@code AdminUserApi} / {@code PermissionApi}：审批人解析（yudao-module-system-api）。</li>
 * </ul>
 *
 * @author foray
 */
@AutoConfiguration
@ComponentScan(basePackageClasses = {
        ProcurementApplicationController.class,
        ProcurementInvoiceController.class,
        ProcurementApplicationService.class,
        ProcurementItemService.class,
        ProcurementInvoiceService.class,
        ProcurementProcessStatusListener.class
})
public class ForayProcurementConfiguration {

}