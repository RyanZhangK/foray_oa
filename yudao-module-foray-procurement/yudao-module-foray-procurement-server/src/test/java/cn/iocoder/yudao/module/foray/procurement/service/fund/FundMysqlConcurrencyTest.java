package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.handler.DefaultDBFieldHandler;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundLedgerDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundPaymentDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundReconciliationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRefundItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRepaymentItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundVoucherDO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.fund.FundController;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundLedgerMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundPaymentMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundQueryMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRefundItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundReconciliationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRepaymentItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundVoucherMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * t23（F1–F6）+ t28（F7–F10）资金写路径真实 MySQL 双连接回归：
 * <p>
 * 1) 统一 open 口径：payment 1000 / 确认 1000 / 冲销 400 / 退款 400 下
 *    item open=400、header=PARTIAL_CONFIRM、paymentRow.pendingConfirmAmount=400、
 *    advance pending=400、refund conflict=400、stats=400、check.ok=true；
 * 2) 锁序 application(id ASC) → payment(id ASC) → repayment/return header → item 在真实并发下的行为：
 *    超额请求被拒、同 entry 不可二次冲销、支付反向依赖检查不被绕过、purchase/cancel 仅成功一次；
 * 3) 双连接不同顺序并发无死锁，confirm 与 ledger/reverse 并发无死锁；
 * 4) F8：退款先于确认 + 多 header（A600/B400）按 A1 §4.1 FIFO 归属冲突，confirm 只加 open−conflict；
 * 5) F9：对账 CANCEL 仅在 rec.repaymentId 的 open items 内释放当前冲突份额，不足报 135 且不改其他 header；
 * 6) F10：itemVO 严格按 A1 §4.3（confirmedAmount=effConfirmed、disputedAmount 仅 OBJECTED 时取 pending、
 *    status 无自定义 REVERSED），覆盖部分确认+void、全冲销、OBJECTED+冲突。
 * <p>
 * 运行前提（F7 安全约束，禁止任何默认回落）：
 * 1) 必须显式提供专用库最小权限账号的凭证：环境变量 FORAY_FUND_IT_CNF 或 JVM 属性 foray.fund.it.cnf；
 *    未提供时通过 JUnit Assumption 跳过，绝不读取仓库内共享凭证（creds/f6.cnf 等）；
 * 2) 必须显式提供专用库名：环境变量 FORAY_FUND_IT_DB 或 JVM 属性 foray.fund.it.db；
 *    拒绝共享/开发库名（f6_phase3、f6_review 等），并在连接后校验 DATABASE() 与库内无非资金表后才执行 DDL；
 * 3) 凭证只从显式提供的专用凭证文件读取，不在日志或断言输出中出现；
 *    本类只清理自己创建的 17 张资金表（tearDown 先 DROP 表再关闭 Spring 上下文/Hikari）；
 * 4) t28 使用 t25 准备的隔离专用库 f6_t28（仅 f6_t28.* 最小权限账号，凭证文件 fund-it-t28.cnf）；
 *    CI 由 t11 创建独立临时库并同样显式传库名+CNF，并按本类 25 例断言零跳过。
 */
class FundMysqlConcurrencyTest {

    /** 库名必须显式传入，禁止回落任何共享库。 */
    private static final String DB_ENV = "FORAY_FUND_IT_DB";
    private static final String DB_PROP = "foray.fund.it.db";
    private static final long FIN = 9001L;
    private static final long PAYER = 9002L;
    private static final long OTHER = 9003L;
    /** AUD-14：经办（有 repayment:create、非财务 allFinance）。 */
    private static final long HANDLER = 9004L;
    /** AUD-09/14：纯付款人（无 repayment:create、无 receivable:return:query）。 */
    private static final long PAYER2 = 9005L;
    /** AUD-14：另一名经办。 */
    private static final long HANDLER2 = 9006L;
    /** AUD-09：仅有 receivable:return:query、但不是财务（allFinance=false）。 */
    private static final long QUERY = 9007L;
    /** t28：仅持有 attachment:download 的普通用户（非财务），用于凭证同租户读取与跨租户隔离。 */
    private static final long DOWNLOADER = 9008L;
    /**
     * G9：仅有应退作废/查询菜单权限、不是真实财务（无 25701 角色）的用户。
     * 该用户被临时授予过真实财务角色后再次回收，用于验证“幂等重放前拒绝”。
     */
    private static final long MENU_VOID = 9009L;

    private static final AtomicLong KEY_SEQ = new AtomicLong();

    /** t28：构造数据时使用的当前租户；默认 1，既有用例不受影响。 */
    private static long CURRENT_TENANT = 1L;

    /** 真实 MySQL 的独立连接（不参与事务），用于 DDL / DELETE / 计数断言。 */
    private static JdbcTemplate jdbc;
    private static HikariDataSource pool;
    private static String jdbcUrl;
    private static String dbUser;
    private static String dbPassword;
    private static String targetDb;
    private static boolean available;
    /** F13：只有确认连到显式传入的专用库且该库为空（0 张表，含同名 17 表也拒绝）后，才允许执行 DDL 与清理。 */
    private static boolean dedicatedDb;

    /** 禁止使用的共享/开发/系统库名（显式传入也不执行 DDL）。 */
    private static final Set<String> FORBIDDEN_DBS = Set.of(
            "f6", "f6_phase3", "f6_review", "foray", "foray_oa", "foray_procurement", "foray_attendance",
            "mysql", "information_schema", "performance_schema", "sys", "ruoyi", "yudao", "yudao_oa");

    private static AnnotationConfigApplicationContext ctx;
    private static FundPurchaseService purchaseService;
    private static FundRepaymentService repaymentService;
    private static FundRefundService refundService;
    private static FundReturnService returnService;
    private static FundLedgerService ledgerService;
    private static FundStatsService statsService;
    private static FundAttachmentService attachmentService;
    private static ProcurementApplicationMapper applicationMapper;
    private static FundPaymentMapper paymentMapper;
    private static FundLedgerMapper ledgerMapper;
    private static FundQueryMapper queryMapper;
    private static FundReconciliationMapper reconciliationMapper;
    private static FundRepaymentItemMapper repaymentItemMapper;
    private static FundRefundItemMapper refundItemMapper;
    private static FundVoucherMapper voucherMapper;

    static final List<String> TABLES = Arrays.asList(
            "foray_procurement_purchaser_designation",
            "foray_procurement_receivable_return_item",
            "foray_procurement_receivable_return",
            "foray_procurement_fund_idempotency",
            "foray_procurement_fund_voucher",
            "foray_procurement_reconciliation",
            "foray_procurement_fund_ledger",
            "foray_procurement_refund_item",
            "foray_procurement_refund",
            "foray_procurement_repayment_item",
            "foray_procurement_repayment",
            "foray_procurement_payment",
            "foray_procurement_purchase",
            "foray_procurement_code_seq",
            "foray_procurement_invoice",
            "foray_procurement_item",
            "foray_procurement_application");

    private static final String[] PERMISSIONS = {
            "foray:procurement:payment:register",
            "foray:procurement:advance:query",
            "foray:procurement:repayment:query",
            "foray:procurement:repayment:create",
            "foray:procurement:repayment:void",
            "foray:procurement:refund:query",
            "foray:procurement:refund:create",
            "foray:procurement:reconcile:query",
            "foray:procurement:reconcile:resolve",
            "foray:procurement:ledger:query",
            "foray:procurement:ledger:reverse",
            "foray:procurement:stats:query",
            "foray:procurement:stats:export",
            "foray:procurement:attachment:upload",
            "foray:procurement:attachment:download",
            "foray:procurement:purchase:cancel",
            "foray:procurement:receivable:return:create",
            "foray:procurement:receivable:return:confirm",
            "foray:procurement:receivable:return:void",
            "foray:procurement:receivable:return:query",
            "foray:procurement:purchaser:designate",
            "foray:procurement:application:query"
    };

    @BeforeAll
    static void setUp() throws Exception {
        // F7：凭证与专用库名都必须显式提供；未提供即跳过，绝不回落仓库内的共享凭证/共享库。
        File cnf = resolveCnf();
        assumeTrue(cnf != null && cnf.isFile(),
                "未显式配置专用库凭证（FORAY_FUND_IT_CNF / foray.fund.it.cnf），跳过真实库并发测试（不回落共享凭证）");
        String db = resolveDb();
        assumeTrue(db != null && !db.isBlank(),
                "未显式配置专用库名（FORAY_FUND_IT_DB / foray.fund.it.db），跳过真实库并发测试（不回落共享库）");
        validateDedicatedDbName(db);
        targetDb = db;
        Properties p = loadCnf(cnf);
        dbUser = clean(p.getProperty("user"));
        dbPassword = clean(p.getProperty("password"));
        String host = clean(p.getProperty("host"));
        String port = clean(p.getProperty("port"));
        jdbcUrl = "jdbc:mysql://" + host + ":" + port + "/" + targetDb
                + "?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        pool = new HikariDataSource();
        pool.setJdbcUrl(jdbcUrl);
        pool.setUsername(dbUser);
        pool.setPassword(dbPassword);
        pool.setMaximumPoolSize(10);
        pool.setMinimumIdle(2);
        pool.setConnectionTimeout(5000);
        pool.setPoolName("foray-it");
        boolean reachable;
        try (Connection ignored = pool.getConnection()) {
            reachable = true;
        } catch (SQLException e) {
            reachable = false;
        }
        if (!reachable) {
            pool.close();
        }
        assumeTrue(reachable, "显式配置的专用 MySQL 目标库不可达，跳过真实库并发测试");

        jdbc = new JdbcTemplate(pool);
        // F13 防线：确实连到显式目标库；目标库必须为空（任何预存表/数据，含同名 17 张资金表，都在 DDL 前拒绝）。
        String current = jdbc.queryForObject("SELECT DATABASE()", String.class);
        if (!targetDb.equals(current)) {
            throw new IllegalStateException("连接到的库 " + current + " 与显式目标库 " + targetDb + " 不一致，拒绝执行 DDL");
        }
        List<String> existing = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = ?", String.class, targetDb);
        ensureEmptyTargetSchema(targetDb, existing);
        // 空库确认后才允许建表/清理；此后本测试创建的表才由 tearDown 清理。
        dedicatedDb = true;
        try {
            for (String ddl : ddlStatements()) {
                jdbc.execute(ddl);
            }
        } catch (RuntimeException e) {
            dropOwnTables();
            throw e;
        }
        available = true;

        ctx = new AnnotationConfigApplicationContext(TestConfig.class);
        purchaseService = ctx.getBean(FundPurchaseService.class);
        repaymentService = ctx.getBean(FundRepaymentService.class);
        refundService = ctx.getBean(FundRefundService.class);
        returnService = ctx.getBean(FundReturnService.class);
        ledgerService = ctx.getBean(FundLedgerService.class);
        statsService = ctx.getBean(FundStatsService.class);
        attachmentService = ctx.getBean(FundAttachmentService.class);
        applicationMapper = ctx.getBean(ProcurementApplicationMapper.class);
        paymentMapper = ctx.getBean(FundPaymentMapper.class);
        ledgerMapper = ctx.getBean(FundLedgerMapper.class);
        queryMapper = ctx.getBean(FundQueryMapper.class);
        reconciliationMapper = ctx.getBean(FundReconciliationMapper.class);
        repaymentItemMapper = ctx.getBean(FundRepaymentItemMapper.class);
        refundItemMapper = ctx.getBean(FundRefundItemMapper.class);
        voucherMapper = ctx.getBean(FundVoucherMapper.class);
    }

    @AfterAll
    static void tearDown() {
        // 先清理表：Spring 上下文关闭时会同时关闭 HikariDataSource，若先 close 上下文则 DROP 会拿不到连接。
        // 仅当 dedicatedDb=true（已确认目标库启动前为空）才执行 DROP；拒绝/失败路径不触碰任何预存对象。
        if (dedicatedDb && jdbc != null) {
            dropOwnTables();
        }
        if (ctx != null) {
            ctx.close();
            ctx = null;
        }
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }

    @BeforeEach
    void reset() {
        SecurityContextHolder.clearContext();
        if (tablesCreated()) {
            for (String t : TABLES) {
                jdbc.execute("DELETE FROM `" + t + "`");
            }
        }
    }

    private static boolean tablesCreated() {
        return ctx != null && jdbc != null;
    }

    // ==================== F1：统一 open 口径场景 ====================

    @Test
    void scenario_payment1000_confirm1000_reverse400_refund400_allViewsConsistent() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long purchaseId = num(purchaseVo.get("id"));
        Long paymentId = paymentIds(purchaseVo).get(0);

        // 归还登记 1000 并确认
        Long rid = repayCreate(PAYER, paymentId, "1000.00");
        repayConfirm(rid);
        as(FIN);
        assertEquals(FundConstants.CONFIRMED, repaymentService.getVO(rid).get("status"));

        // 确认流水部分冲销 400：c=600，open=400
        FundLedgerDO repEntry = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId);
        assertNotNull(reverse(key(), repEntry.getId(), "400.00"));

        // ---- 冲销 400 后全部视图口径一致 ----
        assertMoney("400.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertMoney("400.00", queryMapper.sumOpenByRepayment(rid, 1L));
        assertMoney("400.00", queryMapper.sumRepaymentRemaining(rid, 1L));
        assertMoney("600.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));

        // item open=400（amount - confirmed + reversed - voided）
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>()
                .eq(FundRepaymentItemDO::getRepaymentId, rid));
        assertEquals(1, items.size());
        FundRepaymentItemDO item = items.get(0);
        BigDecimal itemOpen = nz(item.getAmount()).subtract(nz(item.getConfirmedAmount()))
                .add(nz(item.getReversedAmount())).subtract(nz(item.getVoidedAmount()));
        assertMoney("400.00", itemOpen);

        // header=PARTIAL_CONFIRM，明细 status=PARTIAL_CONFIRM
        Map<String, Object> repVo = repaymentService.getVO(rid);
        assertEquals(FundConstants.PARTIAL_CONFIRM, repVo.get("status"));
        Map<String, Object> itemVo = castList(repVo.get("items")).get(0);
        assertEquals(FundConstants.PARTIAL_CONFIRM, itemVo.get("status"));
        // A1 §4.3：itemVO.confirmedAmount = effConfirmed = confirmed(1000) - reversed(400)
        assertMoney("600.00", itemVo.get("confirmedAmount"));

        // paymentRow / purchaseVO / advanceGet
        as(FIN);
        Map<String, Object> purchase = castMap(purchaseService.get(purchaseId));
        Map<String, Object> row = castList(purchase.get("payments")).get(0);
        assertMoney("400.00", row.get("pendingConfirmAmount"));
        assertMoney("400.00", row.get("outstandingAmount"));
        assertMoney("0.00", row.get("conflictAmount"));
        assertMoney("600.00", row.get("confirmedReturnedAmount"));
        assertMoney("1000.00", row.get("netAmount"));
        assertMoney("0.00", row.get("refundAmount"));
        assertMoney("1000.00", row.get("originalAmount"));
        assertEquals("pending_confirm", row.get("status"));

        Map<String, Object> advance = statsService.advanceGet(paymentId);
        assertMoney("400.00", advance.get("pendingConfirmAmount"));
        assertMoney("400.00", advance.get("outstandingAmount"));
        assertMoney("0.00", advance.get("conflictAmount"));

        // stats：pendingConfirmTotal=400、teamOutstandingTotal=400、confirmedReturnedTotal=600
        Map<String, Object> stats = statsService.summary(dateRange());
        assertMoney("400.00", stats.get("pendingConfirmTotal"));
        assertMoney("400.00", stats.get("teamOutstandingTotal"));
        assertMoney("600.00", stats.get("confirmedReturnedTotal"));
        assertMoney("0.00", stats.get("teamReceivableTotal"));
        assertCheckOk(app);

        // ---- 列表 / 我的统计与详情同一 payment 口径 ----
        PageResult<Map<String, Object>> advPage = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> advRow = advPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(advRow);
        assertMoney("400.00", advRow.get("pendingConfirmAmount"));
        assertMoney("400.00", advRow.get("outstandingAmount"));
        assertMoney("0.00", advRow.get("conflictAmount"));
        as(PAYER);
        Map<String, Object> my = statsService.mySummary();
        assertMoney("400.00", my.get("pendingReturnAmount"));
        assertMoney("400.00", my.get("pendingConfirmAmount"));
        assertMoney("600.00", my.get("confirmedReturnedAmount"));
        assertMoney("1000.00", my.get("netAdvance"));
        as(FIN);

        // ---- 退款 400：净应付不足部分派生 conflict 400，不拒绝 ----
        Map<String, Object> refundVo = refundCreate(app, key(),
                Collections.singletonMap(paymentId, "400.00"), "400.00");
        assertMoney("400.00", refundVo.get("conflicts"));
        Map<String, Object> alloc = castList(refundVo.get("allocations")).get(0);
        assertMoney("400.00", alloc.get("createdConflictAmount"));
        assertMoney("0.00", alloc.get("createdReceivableAmount"));
        // 退款 400 冲减 outstanding 400：F=400 保留、U 400→0，派生冲突 400
        assertMoney("400.00", alloc.get("appliedToOutstanding"));
        List<Map<String, Object>> recs = castList(refundVo.get("receivables"));
        assertEquals(1, recs.size());
        assertEquals(FundConstants.REFUND_CONFLICT, recs.get(0).get("type"));
        assertEquals(FundConstants.RECONCILE_OPEN, recs.get(0).get("status"));
        assertMoney("400.00", recs.get(0).get("amount"));

        // 对账记录按归还 header 承接：repaymentId=rid
        List<FundReconciliationDO> recRows = reconciliationMapper.selectList(
                new LambdaQueryWrapper<FundReconciliationDO>()
                        .eq(FundReconciliationDO::getRefundId, refundVo.get("id")));
        assertEquals(1, recRows.size());
        assertEquals(FundConstants.REFUND_CONFLICT, recRows.get(0).getType());
        assertEquals(FundConstants.RECONCILE_OPEN, recRows.get(0).getStatus());
        assertEquals(rid, recRows.get(0).getRepaymentId());
        assertEquals(paymentId, recRows.get(0).getPaymentId());
        assertMoney("400.00", recRows.get(0).getAmount());

        // 退款后：net=600、F=400 保留、u=0、D=400；pending=min(F,U)=0
        assertMoney("400.00", queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        assertMoney("400.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertMoney("0.00", queryMapper.sumConfirmedByPayment(paymentId, 1L).subtract(new BigDecimal("600.00")));
        Map<String, Object> rowAfter = castList(castMap(purchaseService.get(purchaseId)).get("payments")).get(0);
        assertMoney("0.00", rowAfter.get("pendingConfirmAmount"));
        assertMoney("0.00", rowAfter.get("outstandingAmount"));
        assertMoney("400.00", rowAfter.get("conflictAmount"));
        assertMoney("0.00", rowAfter.get("receivableAmount"));
        assertMoney("600.00", rowAfter.get("netAmount"));
        assertMoney("400.00", rowAfter.get("refundAmount"));
        assertEquals("pending_confirm", rowAfter.get("status"));

        Map<String, Object> advanceAfter = statsService.advanceGet(paymentId);
        assertMoney("0.00", advanceAfter.get("pendingConfirmAmount"));
        assertMoney("0.00", advanceAfter.get("outstandingAmount"));
        assertMoney("400.00", advanceAfter.get("conflictAmount"));

        Map<String, Object> statsAfter = statsService.summary(dateRange());
        assertMoney("0.00", statsAfter.get("pendingConfirmTotal"));
        assertMoney("0.00", statsAfter.get("teamOutstandingTotal"));
        assertMoney("400.00", statsAfter.get("refundTotal"));
        assertMoney("600.00", statsAfter.get("netSpendTotal"));
        assertMoney("0.00", statsAfter.get("teamReceivableTotal"));

        // ---- 退款后：列表 / 我的统计 / 对账列表与详情口径一致；反向门槛仍拒绝支付流水 ----
        PageResult<Map<String, Object>> advPageAfter = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> advRowAfter = advPageAfter.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(advRowAfter);
        assertMoney("0.00", advRowAfter.get("pendingConfirmAmount"));
        assertMoney("0.00", advRowAfter.get("outstandingAmount"));
        assertMoney("400.00", advRowAfter.get("conflictAmount"));
        assertMoney("400.00", advRowAfter.get("refundAmount"));
        assertMoney("600.00", advRowAfter.get("netAmount"));
        as(PAYER);
        Map<String, Object> myAfter = statsService.mySummary();
        assertMoney("0.00", myAfter.get("pendingReturnAmount"));
        assertMoney("0.00", myAfter.get("pendingConfirmAmount"));
        assertMoney("400.00", myAfter.get("refundTotal"));
        assertMoney("600.00", myAfter.get("netAdvance"));
        assertMoney("0.00", myAfter.get("disputedAmount"));
        as(FIN);
        PageResult<Map<String, Object>> recPage = refundService.reconcilePage(new LinkedHashMap<>(), 1, 10);
        Map<String, Object> recRow = recPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(recRow);
        assertEquals(FundConstants.REFUND_CONFLICT, recRow.get("type"));
        assertEquals(FundConstants.RECONCILE_OPEN, recRow.get("status"));
        assertMoney("400.00", recRow.get("amount"));
        PageResult<Map<String, Object>> refundPage = refundService.refundPage(new LinkedHashMap<>(), 1, 10);
        assertEquals(1L, refundPage.getTotal());
        assertMoney("400.00", refundPage.getList().get(0).get("conflicts"));
        // 同一 payment 的反向门槛：仍有确认 600，PAYMENT_REGISTERED 反向必须拒绝
        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                failCode(runOne(() -> reverse(key(), payEntry.getId(), "1000.00"))));
        assertMoney("0.00", nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount()));
        assertCheckOk(app);
    }

    // ==================== F2/F5：全额确认后 PAYMENT_REGISTERED 反向必须拒绝 ====================

    @Test
    void fullConfirm_thenPaymentRegisteredReverseRejected_afterRepaymentReverseStillRejected() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long paymentId = paymentIds(purchaseVo).get(0);
        Long rid = repayCreate(PAYER, paymentId, "1000.00");
        repayConfirm(rid);

        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);
        // 确认后直接反向支付流水：命中“已发生确认”门槛 → CONFLICT（140）
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                failCode(runOne(() -> reverse(key(), payEntry.getId(), "1000.00"))));
        assertMoney("0.00", nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount()));

        // 冲销确认流水 1000 后：c=0，但 openF=1000（open>0）仍应拒绝 PAYMENT_REGISTERED 反向
        FundLedgerDO repEntry = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId);
        assertNotNull(reverse(key(), repEntry.getId(), "1000.00"));
        assertMoney("0.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));
        assertMoney("1000.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                failCode(runOne(() -> reverse(key(), payEntry.getId(), "1000.00"))));
        assertMoney("0.00", nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount()));
        assertCheckOk(app);
    }

    // ==================== F3/F4：真实 MySQL 双连接并发（不同幂等键） ====================

    @Test
    void concurrentRefundCreates_differentKeys_neverExceedNet() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);

        List<Object> results = runTogether(
                () -> refundCreate(app, key(), Collections.singletonMap(paymentId, "600.00"), "600.00"),
                () -> refundCreate(app, key(), Collections.singletonMap(paymentId, "600.00"), "600.00"));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_REFUND_EXCEEDS_REMAINING.getCode());

        assertMoney("600.00", queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        assertMoney("0.00", paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount());
        assertEquals(1, count("foray_procurement_refund"));
        assertCheckOk(app);
    }

    @Test
    void concurrentRepaymentCreates_differentKeys_neverExceedAvailable() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);

        List<Object> results = runTogether(
                () -> repayCreate(PAYER, paymentId, "600.00"),
                () -> repayCreate(PAYER, paymentId, "600.00"));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_REPAYMENT_EXCEEDS_AVAILABLE.getCode());

        assertMoney("600.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertMoney("600.00", queryMapper.sumOpenByRepayment(repaymentHeaderIdOf(paymentId), 1L));
        assertMoney("600.00", queryMapper.sumRepaymentRemaining(repaymentHeaderIdOf(paymentId), 1L));
        assertEquals(1, count("foray_procurement_repayment"));
        assertCheckOk(app);
    }

    @Test
    void concurrentReturnCreates_differentKeys_neverExceedR0() throws Exception {
        Long app = newApplication();
        Long paymentId = prepareReturnable(app, "1000.00", "400.00");
        Long v1 = voucher(PAYER);
        Long v2 = voucher(PAYER);

        List<Object> results = runTogether(
                () -> returnCreate(PAYER, v1, key(), "400.00", paymentId),
                () -> returnCreate(PAYER, v2, key(), "400.00", paymentId));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_RECEIVABLE_RETURN_EXCEEDS_RECEIVABLE.getCode());

        assertMoney("400.00", queryMapper.sumReturnOpenByPayment(paymentId, 1L));
        assertMoney("400.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));
        assertMoney("0.00", queryMapper.sumReturnConfirmedByPayment(paymentId, 1L));
        assertEquals(1, count("foray_procurement_receivable_return"));
        assertCheckOk(app);
    }

    @Test
    void concurrentReturnConfirms_sameHeader_onlyOneSucceeds() throws Exception {
        Long app = newApplication();
        Long paymentId = prepareReturnable(app, "1000.00", "400.00");
        Long v = voucher(PAYER);
        Map<String, Object> created = asMap(runOne(() -> returnCreate(PAYER, v, key(), "400.00", paymentId)));
        Long returnId = idOf(created);

        List<Object> results = runTogether(
                () -> returnConfirm(returnId, key()),
                () -> returnConfirm(returnId, key()));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_RECEIVABLE_RETURN_STATUS_CONFLICT.getCode());

        assertMoney("400.00", queryMapper.sumReturnConfirmedByPayment(paymentId, 1L));
        assertMoney("0.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));
        assertEquals(1, count("foray_procurement_fund_ledger WHERE biz_type = 'RECEIVABLE_RETURN_CONFIRMED'"));
        assertCheckOk(app);
    }

    @Test
    void concurrentReturnConfirms_twoHeaders_bothSucceedWithinR0() throws Exception {
        Long app = newApplication();
        Long paymentId = prepareReturnable(app, "1000.00", "600.00");
        Long v1 = voucher(PAYER);
        Long v2 = voucher(PAYER);
        Long r1 = idOf(asMap(runOne(() -> returnCreate(PAYER, v1, key(), "300.00", paymentId))));
        Long r2 = idOf(asMap(runOne(() -> returnCreate(PAYER, v2, key(), "300.00", paymentId))));
        assertMoney("600.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));

        List<Object> results = runTogether(
                () -> returnConfirm(r1, key()),
                () -> returnConfirm(r2, key()));
        assertAllSuccess(results);
        assertMoney("600.00", queryMapper.sumReturnConfirmedByPayment(paymentId, 1L));
        assertMoney("0.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));
        assertEquals(2, count("foray_procurement_fund_ledger WHERE biz_type = 'RECEIVABLE_RETURN_CONFIRMED'"));
        assertCheckOk(app);
    }

    @Test
    void sameEntryReverseTwice_concurrently_onlyOneFullReverse() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);

        List<Object> results = runTogether(
                () -> reverse(key(), payEntry.getId(), "1000.00"),
                () -> reverse(key(), payEntry.getId(), "1000.00"));
        assertOneSuccessOneFailure(results,
                ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                ErrorCodeConstants.FUND_LEDGER_REVERSE_EXCEEDS.getCode());

        assertMoney("1000.00", nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount()));
        assertMoney("0.00", queryMapper.sumPaymentEffectiveByApplication(app, 1L));
        assertEquals(1, ledgerMapper.selectList(new LambdaQueryWrapper<FundLedgerDO>()
                .eq(FundLedgerDO::getBizType, FundConstants.BIZ_REVERSAL)
                .eq(FundLedgerDO::getReversalOfId, payEntry.getId())).size());
        assertCheckOk(app);
    }

    @Test
    void paymentReverse_vsConcurrentRefund_mutuallyExclusive() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);

        List<Object> results = runTogether(
                () -> reverse(key(), payEntry.getId(), "1000.00"),
                () -> refundCreate(app, key(), Collections.singletonMap(paymentId, "400.00"), "400.00"));
        assertOneSuccessOneFailure(results,
                ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                ErrorCodeConstants.FUND_REFUND_EXCEEDS_REMAINING.getCode());

        BigDecimal reversed = nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount());
        BigDecimal refundEff = nz(queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        if (reversed.compareTo(new BigDecimal("1000.00")) == 0) {
            assertMoney("1000.00", reversed);
            assertMoney("0.00", refundEff);
        } else {
            assertMoney("0.00", reversed);
            assertMoney("400.00", refundEff);
        }
        assertCheckOk(app);
    }

    @Test
    void paymentReverse_vsConcurrentRepaymentConfirm_mutuallyExclusive() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long rid = repayCreate(PAYER, paymentId, "1000.00");
        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);

        List<Object> results = runTogether(
                () -> reverse(key(), payEntry.getId(), "1000.00"),
                () -> repayConfirm(rid));
        assertOneSuccessOneFailure(results,
                ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                ErrorCodeConstants.FUND_REPAYMENT_NO_CONFIRMABLE.getCode());

        BigDecimal reversed = nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount());
        BigDecimal confirmed = nz(queryMapper.sumConfirmedByPayment(paymentId, 1L));
        if (reversed.compareTo(new BigDecimal("1000.00")) == 0) {
            assertMoney("1000.00", reversed);
            assertMoney("0.00", confirmed);
        } else {
            assertMoney("0.00", reversed);
            assertMoney("1000.00", confirmed);
        }
        assertCheckOk(app);
    }

    @Test
    void repaymentConfirm_parallelReverse_noDeadlock() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long r1 = repayCreate(PAYER, paymentId, "400.00");
        Long r2 = repayCreate(PAYER, paymentId, "600.00");
        repayConfirm(r1);
        FundLedgerDO repEntry = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId);
        assertEquals(r1, repEntry.getRepaymentId());

        List<Object> results = runTogether(
                () -> reverse(key(), repEntry.getId(), "400.00"),
                () -> repayConfirm(r2));
        assertAllSuccess(results);

        // 最终：R1 冲销 400 → c=600，open=400（R1），R2 全部确认
        assertMoney("600.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));
        assertMoney("400.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertMoney("400.00", queryMapper.sumOpenByRepayment(r1, 1L));
        assertMoney("0.00", queryMapper.sumOpenByRepayment(r2, 1L));
        // R1 全部确认被冲销：confirmed=0、open=400，回到待确认；R2 全额确认
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentService.getVO(r1).get("status"));
        assertEquals(FundConstants.CONFIRMED, repaymentService.getVO(r2).get("status"));
        assertCheckOk(app);
    }

    @Test
    void returnConfirm_parallelRefundReverse_noDeadlock() throws Exception {
        Long app = newApplication();
        Long paymentId = prepareReturnable(app, "1000.00", "500.00");
        Long v = voucher(PAYER);
        Long returnId = idOf(asMap(runOne(() -> returnCreate(PAYER, v, key(), "400.00", paymentId))));
        FundLedgerDO refundEntry = singleEntry(FundConstants.BIZ_REFUND_REGISTERED, paymentId);

        List<Object> results = runTogether(
                () -> returnConfirm(returnId, key()),
                () -> reverse(key(), refundEntry.getId(), "500.00"));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_RECEIVABLE_RETURN_CONFLICT.getCode());

        // confirm 必须成功且 T=400；退款反向因 T+inFlight>0 被拒
        assertEquals(FundConstants.CONFIRMED, returnService.getVO(returnId).get("status"));
        assertMoney("400.00", queryMapper.sumReturnConfirmedByPayment(paymentId, 1L));
        assertMoney("0.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));
        assertMoney("500.00", queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        assertCheckOk(app);
    }

    @Test
    void purchaseCancel_sameKey_concurrently_onlyOneCancelEvent() throws Exception {
        Long app = newApplication();
        Long purchaseId = num(registerPayments(app, PAYER, "1000.00").get("id"));
        String sameKey = key();

        List<Object> results = runTogether(
                () -> cancelPurchase(PAYER, sameKey, purchaseId),
                () -> cancelPurchase(PAYER, sameKey, purchaseId));
        assertAllSuccess(results);
        assertEquals(1, count("foray_procurement_fund_ledger WHERE biz_type = 'PURCHASE_CANCELLED'"));
        assertEquals(FundConstants.PURCHASE_CANCELLED,
                castMap(purchaseService.get(purchaseId)).get("status"));
    }

    @Test
    void purchaseCancel_differentKeys_onlyOneSucceeds() throws Exception {
        Long app = newApplication();
        Long purchaseId = num(registerPayments(app, PAYER, "1000.00").get("id"));

        List<Object> results = runTogether(
                () -> cancelPurchase(PAYER, key(), purchaseId),
                () -> cancelPurchase(PAYER, key(), purchaseId));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_PURCHASE_STATUS_CONFLICT.getCode());
        assertEquals(1, count("foray_procurement_fund_ledger WHERE biz_type = 'PURCHASE_CANCELLED'"));
    }

    @Test
    void concurrentRefundCreates_oppositePaymentOrder_noDeadlock() throws Exception {
        Long app = newApplication();
        List<Long> pids = paymentIds(registerPayments(app, PAYER, "1000.00", "1000.00"));
        Long p1 = pids.get(0);
        Long p2 = pids.get(1);

        Map<Long, String> orderA = new LinkedHashMap<>();
        orderA.put(p2, "300.00");
        orderA.put(p1, "300.00");
        Map<Long, String> orderB = new LinkedHashMap<>();
        orderB.put(p1, "300.00");
        orderB.put(p2, "300.00");

        List<Object> results = runTogether(
                () -> refundCreate(app, key(), orderA, "600.00"),
                () -> refundCreate(app, key(), orderB, "600.00"));
        assertAllSuccess(results);
        assertMoney("600.00", queryMapper.sumRefundEffectiveByPayment(p1, 1L));
        assertMoney("600.00", queryMapper.sumRefundEffectiveByPayment(p2, 1L));
        assertCheckOk(app);
    }

    @Test
    void concurrentReturnCreates_oppositePaymentOrder_noDeadlock() throws Exception {
        Long app = newApplication();
        List<Long> pids = paymentIds(registerPayments(app, PAYER, "1000.00", "1000.00"));
        Long p1 = pids.get(0);
        Long p2 = pids.get(1);
        // 每笔支付：确认 1000 → 退款 400 → R0=400
        repayConfirm(repayCreate(PAYER, p1, "1000.00"));
        repayConfirm(repayCreate(PAYER, p2, "1000.00"));
        refundCreate(app, key(), Collections.singletonMap(p1, "400.00"), "400.00");
        refundCreate(app, key(), Collections.singletonMap(p2, "400.00"), "400.00");

        Long v1 = voucher(PAYER);
        Long v2 = voucher(PAYER);
        List<Map<String, Object>> itemsA = new ArrayList<>();
        itemsA.add(body("paymentId", p2, "amount", new BigDecimal("200.00")));
        itemsA.add(body("paymentId", p1, "amount", new BigDecimal("200.00")));
        List<Map<String, Object>> itemsB = new ArrayList<>();
        itemsB.add(body("paymentId", p1, "amount", new BigDecimal("200.00")));
        itemsB.add(body("paymentId", p2, "amount", new BigDecimal("200.00")));

        List<Object> results = runTogether(
                () -> returnCreateRaw(PAYER, v1, key(), itemsA, "400.00"),
                () -> returnCreateRaw(PAYER, v2, key(), itemsB, "400.00"));
        assertAllSuccess(results);
        assertMoney("400.00", queryMapper.sumInFlightReturnByPayment(p1, 1L));
        assertMoney("400.00", queryMapper.sumInFlightReturnByPayment(p2, 1L));
        assertCheckOk(app);
    }

    @Test
    void paymentReverse_blockedWhileReceivableReturnPending() throws Exception {
        Long app = newApplication();
        Long paymentId = prepareReturnable(app, "1000.00", "400.00");
        Long v = voucher(PAYER);
        Long returnId = idOf(asMap(runOne(() -> returnCreate(PAYER, v, key(), "300.00", paymentId))));
        assertNotNull(returnService.getVO(returnId));
        assertMoney("300.00", queryMapper.sumInFlightReturnByPayment(paymentId, 1L));
        // A1 §3.5 return open = amount - confirmed - voided：待确认返还的 open=300
        assertMoney("300.00", queryMapper.sumReturnOpenByPayment(paymentId, 1L));

        FundLedgerDO payEntry = singleEntry(FundConstants.BIZ_PAYMENT_REGISTERED, paymentId);
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(),
                failCode(runOne(() -> reverse(key(), payEntry.getId(), "1000.00"))));
        assertMoney("0.00", nz(paymentMapper.selectByIdAndTenant(paymentId, 1L).getReversedAmount()));
        assertCheckOk(app);
    }

    // ==================== F5：同一 entry 并发部分冲销（锁定读最新 reversed/entryRemain） ====================

    @Test
    void sameRepaymentEntryPartialReverse_concurrently_remainRespected() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long rid = repayCreate(PAYER, paymentId, "1000.00");
        repayConfirm(rid);
        FundLedgerDO repEntry = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId);

        // 两笔并发各 600：Σ=1200 > 1000，仅一笔成功；第二笔必须看到最新 entryRemain=400 并拒绝
        List<Object> results = runTogether(
                () -> reverse(key(), repEntry.getId(), "600.00"),
                () -> reverse(key(), repEntry.getId(), "600.00"));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_LEDGER_REVERSE_EXCEEDS.getCode());
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>()
                .eq(FundRepaymentItemDO::getRepaymentId, rid));
        assertEquals(1, items.size());
        assertMoney("600.00", nz(items.get(0).getReversedAmount()));
        assertMoney("400.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));
        assertMoney("600.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertEquals(FundConstants.PARTIAL_CONFIRM, repaymentService.getVO(rid).get("status"));

        // 余量 400 可继续部分冲销 → 全部冲销后回待确认
        assertNotNull(reverse(key(), repEntry.getId(), "400.00"));
        assertMoney("1000.00", nz(repaymentItemMapper.selectByIdAndTenant(items.get(0).getId(), 1L).getReversedAmount()));
        assertMoney("0.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));
        assertMoney("1000.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentService.getVO(rid).get("status"));
        assertCheckOk(app);
    }

    @Test
    void sameRefundEntryPartialReverse_concurrently_itemReversedNotLost() throws Exception {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        // 全额退款 1000：refund_item.amount=1000
        Long refundId = idOf(refundCreate(app, key(), Collections.singletonMap(paymentId, "1000.00"), "1000.00"));
        FundLedgerDO refundEntry = singleEntry(FundConstants.BIZ_REFUND_REGISTERED, paymentId);

        // 两笔并发各 600：仅一笔成功；refund_item.reversedAmount 在 FOR UPDATE 重读后累加 600
        List<Object> results = runTogether(
                () -> reverse(key(), refundEntry.getId(), "600.00"),
                () -> reverse(key(), refundEntry.getId(), "600.00"));
        assertOneSuccessOneFailure(results, ErrorCodeConstants.FUND_LEDGER_REVERSE_EXCEEDS.getCode());
        assertMoney("400.00", queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        List<FundRefundItemDO> items = refundItemMapper.selectList(new LambdaQueryWrapper<FundRefundItemDO>()
                .eq(FundRefundItemDO::getRefundId, refundId));
        assertEquals(1, items.size());
        assertMoney("600.00", nz(items.get(0).getReversedAmount()));
        assertMoney("400.00", nz(items.get(0).getAmount()).subtract(nz(items.get(0).getReversedAmount())));

        // 剩余 400 可继续部分冲销，累计后 refund effective=0
        assertNotNull(reverse(key(), refundEntry.getId(), "400.00"));
        assertMoney("0.00", queryMapper.sumRefundEffectiveByPayment(paymentId, 1L));
        FundRefundItemDO itemAfter = refundItemMapper.selectByIdAndTenant(items.get(0).getId(), 1L);
        assertMoney("1000.00", nz(itemAfter.getReversedAmount()));
        assertCheckOk(app);
    }

    // ==================== F8：先退款后确认 + 多 header 的 FIFO 冲突归属 ====================

    @Test
    void refundBeforeConfirm_multiHeader_confirmableFollowsFifoConflict() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        // 两个归还 header：A=600（先）、B=400（后）
        Long ridA = repayCreate(PAYER, paymentId, "600.00");
        Long ridB = repayCreate(PAYER, paymentId, "400.00");
        // 退款 300 → net=700、F=1000、U=700、D=300；FIFO 归属 A
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");
        FundReconciliationDO rec = singleRefundConflict(idOf(refundVo));
        assertEquals(ridA, rec.getRepaymentId(), "冲突应按 FIFO 归属最早的 header A");
        assertMoney("300.00", rec.getAmount());

        // VO：A conflict=300、pending=300（未 OBJECTED 故 disputed=0）、PENDING_CONFIRM
        Map<String, Object> itemA0 = repItemVO(ridA);
        assertMoney("300.00", itemA0.get("conflictAmount"));
        assertMoney("0.00", itemA0.get("disputedAmount"));
        assertEquals("PENDING_CONFIRM", itemA0.get("status"));
        assertMoney("0.00", itemA0.get("confirmedAmount"));

        // confirm A：只能确认 open(600)-conflict(300)=300（旧实现会确认 600）
        repayConfirm(ridA);
        Map<String, Object> voA = repaymentVO(ridA);
        assertEquals(FundConstants.PARTIAL_CONFIRM, voA.get("status"));
        Map<String, Object> itemA = castList(voA.get("items")).get(0);
        assertMoney("300.00", itemA.get("confirmedAmount"));
        assertMoney("300.00", itemA.get("conflictAmount"));
        assertEquals("PARTIAL_CONFIRM", itemA.get("status"));

        // confirm B：open=400、conflict=0 → 400 全部可确认
        repayConfirm(ridB);
        Map<String, Object> voB = repaymentVO(ridB);
        assertEquals(FundConstants.CONFIRMED, voB.get("status"));
        Map<String, Object> itemB = castList(voB.get("items")).get(0);
        assertMoney("400.00", itemB.get("confirmedAmount"));
        assertMoney("0.00", itemB.get("conflictAmount"));
        assertEquals("CONFIRMED", itemB.get("status"));

        // C=700、F=300、D=300；check 恒等式成立
        assertMoney("700.00", queryMapper.sumConfirmedByPayment(paymentId, 1L));
        assertMoney("300.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertMoney("300.00", queryMapper.sumOpenByRepayment(ridA, 1L));
        assertMoney("0.00", queryMapper.sumOpenByRepayment(ridB, 1L));
        assertCheckOk(app);
    }

    @Test
    void refundBeforeConfirm_multiHeader_earlierHeaderFullyBlocked_whenRefundExceedsLater() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "600.00");
        Long ridB = repayCreate(PAYER, paymentId, "400.00");
        // 退款 600 → net=400、F=1000、U=400、D=600；FIFO：A 全被冻结 600、B 0
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "600.00"), "600.00");
        FundReconciliationDO rec = singleRefundConflict(idOf(refundVo));
        assertEquals(ridA, rec.getRepaymentId());
        assertMoney("600.00", rec.getAmount());

        // A：open=600、conflict=600 → 无 confirmable → FUND_REPAYMENT_NO_CONFIRMABLE，且未改动
        Map<String, Object> itemA = repItemVO(ridA);
        assertMoney("600.00", itemA.get("conflictAmount"));
        assertEquals("PENDING_CONFIRM", itemA.get("status"));
        Exception ex = null;
        try {
            repayConfirm(ridA);
        } catch (Exception e) {
            ex = e;
        }
        assertNotNull(ex, "A 应因冲突无 confirmable 而失败");
        assertTrue(ex instanceof ServiceException, "期望 ServiceException 实际 " + ex);
        assertEquals(ErrorCodeConstants.FUND_REPAYMENT_NO_CONFIRMABLE.getCode(), ((ServiceException) ex).getCode());
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentVO(ridA).get("status"));
        assertMoney("0.00", nz(repaymentItemMapper.selectByIdAndTenant(num(itemA.get("id")), 1L).getConfirmedAmount()));

        // B：open=400、conflict=0 → 可全额确认
        repayConfirm(ridB);
        assertEquals(FundConstants.CONFIRMED, repaymentVO(ridB).get("status"));
        assertMoney("400.00", nz(repaymentItemMapper.selectByIdAndTenant(num(repItemVO(ridB).get("id")), 1L).getConfirmedAmount()));
        assertMoney("0.00", queryMapper.sumOpenByRepayment(ridB, 1L));
        assertMoney("600.00", queryMapper.sumOpenByRepayment(ridA, 1L));
        assertCheckOk(app);
    }

    // ==================== F9：对账 CANCEL 仅释放该 header 自己的当前冲突份额 ====================

    @Test
    void reconcileCancel_ownShareInsufficient_reports135_andLeavesOtherHeaderUntouched() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "200.00");
        Long ridB = repayCreate(PAYER, paymentId, "400.00");
        // C 把 payment 的 open 补满 1000（A 200 + B 400 + C 400），退款 300 后 D=300
        repayCreate(PAYER, paymentId, "400.00");
        // 退款 300 → D=300，FIFO：A(open=200) conflict=200、B(open=400) conflict=100
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");
        List<FundReconciliationDO> recs = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, idOf(refundVo))
                .eq(FundReconciliationDO::getType, FundConstants.REFUND_CONFLICT));
        assertEquals(2, recs.size(), "跨 header 的冲突应分两条记录");
        FundReconciliationDO recA = null;
        for (FundReconciliationDO r : recs) {
            if (ridA.equals(r.getRepaymentId())) recA = r;
        }
        assertNotNull(recA, "应存在 A header 的冲突记录");
        assertMoney("200.00", recA.getAmount());

        // 夹具：A 上一条金额 300 的 OPEN 记录（A 当前冲突份额只有 200）
        FundReconciliationDO staleA = FundReconciliationDO.builder()
                .type(FundConstants.REFUND_CONFLICT).applicationId(app).paymentId(paymentId)
                .repaymentId(ridA).amount(new BigDecimal("300.00")).status("OPEN")
                .reason("F9 夹具").createdBy(FIN).createdByName("财务").build();
        reconciliationMapper.insert(staleA);

        // CANCEL staleA：A 当前份额 200 < 300 → 135；不改 A、不改 B
        as(FIN);
        Exception ex = null;
        try {
            refundService.resolve(body("id", staleA.getId(), "idempotencyKey", key(), "action", "CANCEL", "reason", "F9"));
        } catch (Exception e) {
            ex = e;
        }
        assertNotNull(ex, "A 当前冲突份额不足时 CANCEL 应失败");
        assertTrue(ex instanceof ServiceException, "期望 ServiceException 实际 " + ex);
        assertEquals(ErrorCodeConstants.FUND_RECONCILE_AMOUNT_CONFLICT.getCode(), ((ServiceException) ex).getCode());
        assertEquals("OPEN", reconciliationMapper.selectByIdAndTenant(staleA.getId(), 1L).getStatus());
        assertMoney("0.00", nz(repaymentItemMapper.selectByIdAndTenant(repItemId(ridA), 1L).getVoidedAmount()));
        assertMoney("0.00", nz(repaymentItemMapper.selectByIdAndTenant(repItemId(ridB), 1L).getVoidedAmount()));
        assertMoney("1000.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertEquals("OPEN", reconciliationMapper.selectByIdAndTenant(recA.getId(), 1L).getStatus());
        Map<String, Object> itemA = repItemVO(ridA);
        assertMoney("200.00", itemA.get("conflictAmount"));
        Map<String, Object> itemB = repItemVO(ridB);
        assertMoney("100.00", itemB.get("conflictAmount"));
        assertCheckOk(app);
    }

    @Test
    void reconcileCancel_onlyReleasesOwnHeaderConflict() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "600.00");
        Long ridB = repayCreate(PAYER, paymentId, "400.00");
        // 退款 300 → D=300，FIFO 冲突记录归属 A（A=300、B=0）
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");
        FundReconciliationDO recA = singleRefundConflict(idOf(refundVo));
        assertEquals(ridA, recA.getRepaymentId());
        assertMoney("300.00", recA.getAmount());

        as(FIN);
        Map<String, Object> resolved = refundService.resolve(
                body("id", recA.getId(), "idempotencyKey", key(), "action", "CANCEL", "reason", "F9 释放"));
        assertEquals("CANCEL", resolved.get("resolution"));
        assertMoney("300.00", nz(repaymentItemMapper.selectByIdAndTenant(repItemId(ridA), 1L).getVoidedAmount()));
        assertMoney("0.00", nz(repaymentItemMapper.selectByIdAndTenant(repItemId(ridB), 1L).getVoidedAmount()));
        assertMoney("700.00", queryMapper.sumOpenByPayment(paymentId, 1L));
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentVO(ridA).get("status"));
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentVO(ridB).get("status"));
        assertMoney("300.00", queryMapper.sumOpenByRepayment(ridA, 1L));
        assertMoney("400.00", queryMapper.sumOpenByRepayment(ridB, 1L));
        assertCheckOk(app);
    }

    // ==================== F10：itemVO 严格按 A1 §4.3 ====================

    @Test
    void itemVo_partialConfirmAndVoidAndFullReverse_statusPerContract() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long rid = repayCreate(PAYER, paymentId, "1000.00");
        repayConfirm(rid);
        FundLedgerDO entry = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId);
        as(FIN);
        reverse(key(), entry.getId(), "400.00");

        // 部分确认（effConfirmed=600、open=400）→ PARTIAL_CONFIRM，disputed=0、conflict=0
        Map<String, Object> partial = repItemVO(rid);
        assertMoney("600.00", partial.get("confirmedAmount"));
        assertMoney("0.00", partial.get("disputedAmount"));
        assertMoney("0.00", partial.get("conflictAmount"));
        assertEquals("PARTIAL_CONFIRM", partial.get("status"));

        // void 后：effConfirmed 仍 600；header=VOIDED → item VOIDED，confirmedAmount=600
        as(FIN);
        repaymentService.voidRepayment(key(), body("repaymentId", rid, "reason", "F10 部分确认后作废"));
        Map<String, Object> voided = repItemVO(rid);
        assertMoney("600.00", voided.get("confirmedAmount"));
        assertEquals("VOIDED", voided.get("status"));

        // 另一支付：全额确认后把确认流水全额冲销 → effConfirmed=0，无 REVERSED 状态，回 PENDING_CONFIRM
        Long app2 = newApplication();
        Long paymentId2 = paymentIds(registerPayments(app2, PAYER, "500.00")).get(0);
        Long rid2 = repayCreate(PAYER, paymentId2, "500.00");
        repayConfirm(rid2);
        FundLedgerDO entry2 = singleEntry(FundConstants.BIZ_REPAYMENT_CONFIRMED, paymentId2);
        as(FIN);
        reverse(key(), entry2.getId(), "500.00");
        Map<String, Object> reverted = repItemVO(rid2);
        assertMoney("0.00", reverted.get("confirmedAmount"));
        assertMoney("0.00", reverted.get("conflictAmount"));
        assertEquals("PENDING_CONFIRM", reverted.get("status"));
        assertFalse("REVERSED".equals(reverted.get("status")));
        assertEquals(FundConstants.PENDING_CONFIRM, repaymentVO(rid2).get("status"));
        assertCheckOk(app);
        assertCheckOk(app2);
    }

    @Test
    void itemVo_objectedWithConflict_disputedIsPendingAfterFifo() {
        Long app = newApplication();
        Long paymentId = paymentIds(registerPayments(app, PAYER, "1000.00")).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "600.00");
        Long ridB = repayCreate(PAYER, paymentId, "400.00");
        // 退款 300 → D=300，FIFO：A conflict=300、B=0
        refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");
        // A 提出异议（PENDING_CONFIRM，无确认）
        as(PAYER);
        repaymentService.object(key(), body("repaymentId", ridA, "reason", "F10 异议"));
        assertEquals(FundConstants.OBJECTED, repaymentVO(ridA).get("status"));
        // A: open=600、conflict=300 → pending=300 → disputed=300；effConfirmed=0 → OBJECTED
        Map<String, Object> itemA = repItemVO(ridA);
        assertMoney("0.00", itemA.get("confirmedAmount"));
        assertMoney("300.00", itemA.get("conflictAmount"));
        assertMoney("300.00", itemA.get("disputedAmount"));
        assertEquals("OBJECTED", itemA.get("status"));
        // B 未异议：disputed=0、conflict=0、PENDING_CONFIRM
        Map<String, Object> itemB = repItemVO(ridB);
        assertMoney("0.00", itemB.get("disputedAmount"));
        assertMoney("0.00", itemB.get("conflictAmount"));
        assertEquals("PENDING_CONFIRM", itemB.get("status"));
        assertCheckOk(app);
    }

    // ==================== F11/F12：多 header 退款后 disputed 与列表/导出/汇总/统计同一 FIFO ====================

    @Test
    void disputed_noConflict_multiHeader_confirmOtherAndWithdraw_allViewsConsistent() {
        Map<String, Object> purchase = registerPayments(newApplication(), PAYER, "800.00");
        Long purchaseId = idOf(purchase);
        Long paymentId = paymentIds(purchase).get(0);
        Long first = repayCreateAs(FIN, PAYER, paymentId, "300.00");
        Long second = repayCreateAs(FIN, PAYER, paymentId, "500.00");
        assertNoConflictViews(purchaseId, paymentId, second, false, "800.00", "0.00");

        as(PAYER);
        repaymentService.object(key(), body("repaymentId", second, "reason", "第二笔未到账"));
        assertMoney("0.00", repItemVO(first).get("disputedAmount"));
        assertNoConflictViews(purchaseId, paymentId, second, true, "800.00", "0.00");
        asTenant(PAYER, 2L);
        assertMoney("0.00", purchaseService.disputedByPayment(paymentId));
        assertMoney("0.00", statsService.mySummary().get("disputedAmount"));

        repayConfirm(first);
        assertEquals("CONFIRMED", repaymentVO(first).get("status"));
        assertNoConflictViews(purchaseId, paymentId, second, true, "500.00", "300.00");
        as(PAYER);
        repaymentService.withdraw(key(), body("repaymentId", second));
        assertNoConflictViews(purchaseId, paymentId, second, false, "500.00", "300.00");
    }

    private static void assertNoConflictViews(Long purchaseId, Long paymentId, Long second, boolean objected,
                                              String outstanding, String confirmed) {
        String disputed = objected ? "500.00" : "0.00";
        String status = objected ? "OBJECTED" : "PENDING_CONFIRM";
        Map<String, Object> header = repaymentVO(second);
        assertEquals(status, header.get("status"));
        Map<String, Object> item = castList(header.get("items")).get(0);
        assertEquals(status, item.get("status"));
        assertMoney("0.00", item.get("conflictAmount"));
        assertMoney(disputed, item.get("disputedAmount"));
        Map<String, Object> payment = castList(purchaseService.get(purchaseId).get("payments")).get(0);
        as(PAYER);
        for (Map<String, Object> row : List.of(payment, statsService.advanceGet(paymentId))) {
            assertEquals(objected ? "objected" : "pending_confirm", row.get("status"));
            assertMoney("0.00", row.get("conflictAmount"));
            assertMoney(disputed, row.get("disputedAmount"));
            assertMoney(outstanding, row.get("outstandingAmount"));
            assertMoney(outstanding, row.get("pendingConfirmAmount"));
            assertMoney(confirmed, row.get("confirmedReturnedAmount"));
        }
        Map<String, Object> my = statsService.mySummary();
        assertMoney(disputed, my.get("disputedAmount"));
        assertMoney(outstanding, my.get("pendingConfirmAmount"));
        assertMoney(outstanding, my.get("pendingReturnAmount"));
        assertMoney(confirmed, my.get("confirmedReturnedAmount"));
    }

    @Test
    void disputed_fifo_multiHeader_objected_100_refund880_allViewsConsistent() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long purchaseId = num(purchaseVo.get("id"));
        Long paymentId = paymentIds(purchaseVo).get(0);
        // 两笔归还各 100：h1 先登记（FIFO 在前）且提异议，h2 普通待确认；均未确认
        Long ridA = repayCreate(PAYER, paymentId, "100.00");
        Long ridB = repayCreate(PAYER, paymentId, "100.00");
        as(PAYER);
        repaymentService.object(key(), body("repaymentId", ridA, "reason", "F11 异议"));
        // 退款 880 → eff=1000、rf=880、net=120、F=200、U=120、D=80
        // FIFO：(repayment_id ASC) → A conflict=80/pending=20 → disputed=20；B conflict=0/pending=100
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "880.00"), "880.00");
        FundReconciliationDO rec = singleRefundConflict(idOf(refundVo));
        assertEquals(ridA, rec.getRepaymentId(), "冲突应归属 FIFO 最早的 header A");
        assertMoney("80.00", rec.getAmount());

        // itemVO（A1 §4.3）
        Map<String, Object> itemA = repItemVO(ridA);
        assertMoney("80.00", itemA.get("conflictAmount"));
        assertMoney("20.00", itemA.get("disputedAmount"));
        assertMoney("0.00", itemA.get("confirmedAmount"));
        assertEquals("OBJECTED", itemA.get("status"));
        Map<String, Object> itemB = repItemVO(ridB);
        assertMoney("0.00", itemB.get("conflictAmount"));
        assertMoney("0.00", itemB.get("disputedAmount"));
        assertEquals("PENDING_CONFIRM", itemB.get("status"));

        // 支付列表/详情（paymentRow）
        Map<String, Object> row = castList(castMap(purchaseService.get(purchaseId)).get("payments")).get(0);
        assertMoney("20.00", row.get("disputedAmount"));
        assertMoney("80.00", row.get("conflictAmount"));
        assertMoney("120.00", row.get("pendingConfirmAmount"));
        assertMoney("120.00", row.get("outstandingAmount"));
        assertEquals("objected", row.get("status"));

        // advance/get 与 advance/page
        Map<String, Object> advance = statsService.advanceGet(paymentId);
        assertMoney("20.00", advance.get("disputedAmount"));
        assertMoney("120.00", advance.get("pendingConfirmAmount"));
        assertMoney("80.00", advance.get("conflictAmount"));
        assertEquals("objected", advance.get("status"));
        PageResult<Map<String, Object>> advPage = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> advRow = advPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(advRow);
        assertMoney("20.00", advRow.get("disputedAmount"));
        assertEquals("objected", advRow.get("status"));

        // 我的汇总/列表/导出（导出含 status 列）
        as(PAYER);
        Map<String, Object> my = statsService.mySummary();
        assertMoney("20.00", my.get("disputedAmount"));
        assertMoney("120.00", my.get("pendingReturnAmount"));
        assertMoney("120.00", my.get("pendingConfirmAmount"));
        // R1/A1 §6.1：OBJECTED h1(pending20)+PENDING h2(pending100) 均为有效头 → count=2、returnId=null、金额不变
        assertEquals(2L, num(my.get("pendingConfirmCount")), "880：OBJECTED 头应计入，有效头计数应为 2");
        assertNull(my.get("pendingConfirmReturnId"), "两个有效头时 pendingConfirmReturnId 必须为 null");
        assertNull(advance.get("returnId"), "advance/get 行级 returnId 同样仅唯一有效头时给出");
        assertNull(advRow.get("returnId"));
        PageResult<Map<String, Object>> myPage = statsService.myPage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> myRow = myPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(myRow);
        assertMoney("20.00", myRow.get("disputedAmount"));
        assertEquals("objected", myRow.get("status"));
        assertNull(myRow.get("returnId"), "my-page 行级 returnId 仅唯一有效头时给出");
        String myCsv = statsService.myExport(new LinkedHashMap<>());
        assertTrue(myCsv.contains(",objected,"), "my-export 的 status 列应为 objected");
        as(FIN);
        String allCsv = statsService.advanceExport(new LinkedHashMap<>());
        assertTrue(allCsv.contains(",objected,"), "advance-export 的 status 列应为 objected");

        // 统计 as-of：summary 余额 + settleStatus 分类
        Map<String, Object> stats = statsService.summary(dateRange());
        assertMoney("120.00", stats.get("pendingConfirmTotal"));
        assertMoney("120.00", stats.get("teamOutstandingTotal"));
        List<Map<String, Object>> byStatus = statsService.breakdown(body("dimension", "settleStatus"));
        Map<String, Object> objectedRow = byStatus.stream()
                .filter(r -> "objected".equals(r.get("key"))).findFirst().orElse(null);
        assertNotNull(objectedRow, "统计 as-of 应按同一 FIFO 口径归类为 objected: " + byStatus);
        assertMoney("120.00", objectedRow.get("amount"));
        assertEquals(1L, num(objectedRow.get("count")));
        assertCheckOk(app);
    }

    @Test
    void disputed_fifo_multiHeader_objected_100_refund950_disputedZero_allViewsConsistent() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long purchaseId = num(purchaseVo.get("id"));
        Long paymentId = paymentIds(purchaseVo).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "100.00");
        Long ridB = repayCreate(PAYER, paymentId, "100.00");
        as(PAYER);
        repaymentService.object(key(), body("repaymentId", ridA, "reason", "F11 异议"));
        // 退款 950 → eff=1000、rf=950、net=50、F=200、U=50、D=150
        // FIFO：A(open=100) conflict=100/pending=0 → disputed=0；B(open=100) conflict=50/pending=50
        Map<String, Object> refundVo = refundCreate(app, key(), Collections.singletonMap(paymentId, "950.00"), "950.00");
        List<FundReconciliationDO> recs = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, idOf(refundVo))
                .eq(FundReconciliationDO::getType, FundConstants.REFUND_CONFLICT));
        assertEquals(2, recs.size(), "跨 header 的冲突应分两条记录");
        for (FundReconciliationDO r : recs) {
            if (ridA.equals(r.getRepaymentId())) assertMoney("100.00", r.getAmount());
            else if (ridB.equals(r.getRepaymentId())) assertMoney("50.00", r.getAmount());
            else throw new AssertionError("未知 repaymentId: " + r.getRepaymentId());
        }

        // itemVO：A 仍 OBJECTED 但 pending=0 → disputed=0；B conflict=50、PENDING_CONFIRM
        Map<String, Object> itemA = repItemVO(ridA);
        assertMoney("100.00", itemA.get("conflictAmount"));
        assertMoney("0.00", itemA.get("disputedAmount"));
        assertEquals("OBJECTED", itemA.get("status"));
        Map<String, Object> itemB = repItemVO(ridB);
        assertMoney("50.00", itemB.get("conflictAmount"));
        assertMoney("0.00", itemB.get("disputedAmount"));
        assertEquals("PENDING_CONFIRM", itemB.get("status"));

        // 支付列表/详情：disputed=0 → primary 不应误判 objected，回到 pending_confirm
        Map<String, Object> row = castList(castMap(purchaseService.get(purchaseId)).get("payments")).get(0);
        assertMoney("0.00", row.get("disputedAmount"));
        assertMoney("150.00", row.get("conflictAmount"));
        assertMoney("50.00", row.get("pendingConfirmAmount"));
        assertMoney("50.00", row.get("outstandingAmount"));
        assertEquals("pending_confirm", row.get("status"));

        Map<String, Object> advance = statsService.advanceGet(paymentId);
        assertMoney("0.00", advance.get("disputedAmount"));
        assertEquals("pending_confirm", advance.get("status"));
        PageResult<Map<String, Object>> advPage = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> advRow = advPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(advRow);
        assertMoney("0.00", advRow.get("disputedAmount"));
        assertEquals("pending_confirm", advRow.get("status"));

        as(PAYER);
        Map<String, Object> my = statsService.mySummary();
        assertMoney("0.00", my.get("disputedAmount"));
        assertMoney("50.00", my.get("pendingConfirmAmount"));
        // R1/A1 §6.1：A 仍 OBJECTED 但 pending=0 不计；仅 B 为有效头 → count=1、returnId=B
        assertEquals(1L, num(my.get("pendingConfirmCount")), "950：pending=0 的 OBJECTED 头不计入");
        assertEquals(ridB, num(my.get("pendingConfirmReturnId")), "唯一有效头 B 返回其 id");
        assertEquals(ridB, num(advance.get("returnId")));
        assertEquals(ridB, num(advRow.get("returnId")));
        String myCsv = statsService.myExport(new LinkedHashMap<>());
        assertTrue(myCsv.contains(",pending_confirm,"), "my-export 的 status 列应为 pending_confirm（不是 objected）");
        assertFalse(myCsv.contains(",objected,"), "disputed=0 时导出不应出现 objected");
        as(FIN);
        String allCsv = statsService.advanceExport(new LinkedHashMap<>());
        assertTrue(allCsv.contains(",pending_confirm,"), "advance-export 的 status 列应为 pending_confirm");

        // 统计 as-of：settleStatus 应归 pending_confirm，无 objected 行
        List<Map<String, Object>> byStatus = statsService.breakdown(body("dimension", "settleStatus"));
        assertTrue(byStatus.stream().noneMatch(r -> "objected".equals(r.get("key"))),
                "disputed=0 时统计不应出现 objected: " + byStatus);
        Map<String, Object> pendingRow = byStatus.stream()
                .filter(r -> "pending_confirm".equals(r.get("key"))).findFirst().orElse(null);
        assertNotNull(pendingRow, "统计应归 pending_confirm: " + byStatus);
        assertMoney("50.00", pendingRow.get("amount"));
        assertEquals(1L, num(pendingRow.get("count")));
        assertCheckOk(app);
    }

    @Test
    void pendingConfirm_singleHead_returnsId_zeroHeads_returnsNull() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long paymentId = paymentIds(purchaseVo).get(0);

        // 零头：无归还登记 → count=0、returnId=null、金额 0
        as(PAYER);
        Map<String, Object> none = statsService.mySummary();
        assertEquals(0L, num(none.get("pendingConfirmCount")), "无头时 count=0");
        assertNull(none.get("pendingConfirmReturnId"), "无头时 returnId=null");
        assertMoney("0.00", none.get("pendingConfirmAmount"));
        assertNull(statsService.advanceGet(paymentId).get("returnId"));

        // 单头：唯一有效头 → count=1、returnId=该头 id；行级 returnId 同值
        Long rid = repayCreate(PAYER, paymentId, "100.00");
        Map<String, Object> single = statsService.mySummary();
        assertEquals(1L, num(single.get("pendingConfirmCount")));
        assertEquals(rid, num(single.get("pendingConfirmReturnId")), "唯一有效头返回其 id");
        assertMoney("100.00", single.get("pendingConfirmAmount"));
        assertEquals(rid, num(statsService.advanceGet(paymentId).get("returnId")));
        PageResult<Map<String, Object>> myPage = statsService.myPage(new LinkedHashMap<>(), 1, 100);
        Map<String, Object> myRow = myPage.getList().stream()
                .filter(r -> paymentId.equals(num(r.get("paymentId")))).findFirst().orElse(null);
        assertNotNull(myRow);
        assertEquals(rid, num(myRow.get("returnId")));
        as(FIN);
        assertCheckOk(app);

        // 确认完成后回到零头
        repayConfirm(rid);
        as(PAYER);
        Map<String, Object> after = statsService.mySummary();
        assertEquals(0L, num(after.get("pendingConfirmCount")), "确认完成后零有效头");
        assertNull(after.get("pendingConfirmReturnId"), "零有效头时 returnId=null");
        assertMoney("0.00", after.get("pendingConfirmAmount"));
        assertNull(statsService.advanceGet(paymentId).get("returnId"));
    }

    @Test
    void pendingConfirmCount_excludesNonObjectedHeadWithZeroPending() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long paymentId = paymentIds(purchaseVo).get(0);
        Long ridA = repayCreate(PAYER, paymentId, "100.00");
        Long ridB = repayCreate(PAYER, paymentId, "100.00");
        // 退款 950 → F=200、U=50、D=150；FIFO：A(100) conflict=100/pending=0（状态仍 PENDING_CONFIRM），B conflict=50/pending=50
        refundCreate(app, key(), Collections.singletonMap(paymentId, "950.00"), "950.00");
        as(FIN);
        assertEquals("PENDING_CONFIRM", repaymentService.getVO(ridA).get("status"), "A 未异议，状态仍 PENDING_CONFIRM");
        as(PAYER);
        Map<String, Object> my = statsService.mySummary();
        assertEquals(1L, num(my.get("pendingConfirmCount")), "pending=0 的非异议头不应计入有效头");
        assertEquals(ridB, num(my.get("pendingConfirmReturnId")), "唯一剩余有效头为 B");
        assertMoney("50.00", my.get("pendingConfirmAmount"));
        assertEquals(ridB, num(statsService.advanceGet(paymentId).get("returnId")));
        as(FIN);
        assertCheckOk(app);
    }

    // ==================== A #17 资金一致性：AUD-09 / AUD-10 / AUD-14 / AUD-15 ====================

    @Test
    void aud09_returnMyPage_loginOnly_selfScope_andDetailSameAuthority() {
        // 成员 PAYER：有 payment:register 等操作权限，但没有任何财务查询权限（无 receivable:return:query）
        Long app1 = newApplication();
        Map<String, Object> p1 = registerPayments(app1, PAYER, "1000.00");
        Long payment1 = paymentIds(p1).get(0);
        repayConfirm(repayCreate(PAYER, payment1, "1000.00"));
        refundCreate(app1, key(), Collections.singletonMap(payment1, "400.00"), "400.00");
        Long myReturnId = idOf(returnCreate(PAYER, voucher(PAYER), key(), "300.00", payment1));

        // 另一付款人 PAYER2 的应退记录
        Long app2 = newApplication(PAYER2);
        Map<String, Object> p2 = registerPayments(app2, PAYER2, "500.00");
        Long payment2 = paymentIds(p2).get(0);
        repayConfirmAs(PAYER2, repayCreateAs(HANDLER, PAYER2, payment2, "500.00"));
        refundCreate(app2, key(), Collections.singletonMap(payment2, "200.00"), "200.00");
        Long otherReturnId = idOf(returnCreate(PAYER2, voucher(PAYER2), key(), "150.00", payment2));

        as(PAYER);
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("payerUserId", PAYER2); // 试图越权按他人过滤
        PageResult<Map<String, Object>> mine = returnService.myPage(q, 1, 10);
        assertEquals(1L, mine.getTotal(), "myPage 只返回本人记录（忽略查询参数里的他人 payerUserId）");
        assertEquals(myReturnId, num(mine.getList().get(0).get("id")));
        assertEquals(myReturnId, num(returnService.get(myReturnId).get("id")), "本人可看自己的详情");
        assertThrows(AccessDeniedException.class, () -> returnService.get(otherReturnId),
                "普通成员不得查看他人应退详情");

        // 无 return:query 权限时 page 仍必须 403（不得为修复 myPage 而放宽 page）
        assertThrows(AccessDeniedException.class,
                () -> returnService.page(new LinkedHashMap<>(), 1, 10));

        // 跨租户身份（tenantId=2 的无关用户）看不到租户 1 的记录（t28：按不存在处理，不泄露存在性）
        asTenant(OTHER, 2L);
        ServiceException crossReturn = assertThrows(ServiceException.class, () -> returnService.get(myReturnId));
        assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), crossReturn.getCode());
        assertEquals(0L, returnService.myPage(new LinkedHashMap<>(), 1, 10).getTotal(),
                "跨租户身份 myPage 不得返回任何记录");

        as(PAYER2);
        assertEquals(otherReturnId, num(returnService.get(otherReturnId).get("id")));
        assertThrows(AccessDeniedException.class, () -> returnService.get(myReturnId));
        assertEquals(1L, returnService.myPage(new LinkedHashMap<>(), 1, 10).getTotal());

        // 有 return:query 但非财务（allFinance=false）：page 也只能看到本人
        Long app3 = newApplication(QUERY);
        Map<String, Object> p3 = registerPayments(app3, QUERY, "300.00");
        Long payment3 = paymentIds(p3).get(0);
        repayConfirmAs(QUERY, repayCreateAs(HANDLER, QUERY, payment3, "300.00"));
        refundCreate(app3, key(), Collections.singletonMap(payment3, "100.00"), "100.00");
        Long queryReturnId = idOf(returnCreate(QUERY, voucher(QUERY), key(), "50.00", payment3));

        as(QUERY);
        Map<String, Object> q2 = new LinkedHashMap<>();
        q2.put("payerUserId", PAYER);
        PageResult<Map<String, Object>> qPage = returnService.page(q2, 1, 10);
        assertEquals(1L, qPage.getTotal(), "非财务有 query 权限时 page 也必须限定本人范围");
        assertEquals(queryReturnId, num(qPage.getList().get(0).get("id")));
        assertThrows(AccessDeniedException.class, () -> returnService.get(myReturnId));
        assertEquals(queryReturnId, num(returnService.get(queryReturnId).get("id")));

        // 财务（allFinance=true）：可查全部
        as(FIN);
        assertEquals(3L, returnService.page(new LinkedHashMap<>(), 1, 10).getTotal());
        assertEquals(myReturnId, num(returnService.get(myReturnId).get("id")));
        assertEquals(otherReturnId, num(returnService.get(otherReturnId).get("id")));
        assertCheckOk(app1);
        assertCheckOk(app2);
    }

    @Test
    void aud09_14_controllerDetail_usesAuthorizedGetInsteadOfGetVO() throws Exception {
        FundController controller = new FundController();
        FundReturnService rs = mock(FundReturnService.class);
        FundRepaymentService rp = mock(FundRepaymentService.class);
        ReflectionTestUtils.setField(controller, "returnService", rs);
        ReflectionTestUtils.setField(controller, "repaymentService", rp);

        when(rs.get(1L)).thenThrow(new AccessDeniedException("无权查看该应退返还登记"));
        when(rs.getVO(1L)).thenReturn(Collections.singletonMap("id", 1L));
        when(rp.get(2L)).thenThrow(new AccessDeniedException("无权查看该归还登记"));
        when(rp.getVO(2L)).thenReturn(Collections.singletonMap("id", 2L));

        assertThrows(AccessDeniedException.class, () -> controller.returnGet(1L),
                "应退详情端点必须走带权限校验的 get()，不得直接 getVO()");
        assertThrows(AccessDeniedException.class, () -> controller.repaymentGet(2L),
                "归还详情端点必须走带权限校验的 get()，不得直接 getVO()");
        verify(rs).get(1L);
        verify(rs, never()).getVO(1L);
        verify(rp).get(2L);
        verify(rp, never()).getVO(2L);
    }

    @Test
    void aud10_returnConfirm_autoResolvesReceivable_onceWithoutSecondLedgerEntry() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00");
        Long paymentId = paymentIds(purchaseVo).get(0);
        repayConfirm(repayCreate(PAYER, paymentId, "1000.00"));
        Map<String, Object> refundVo = refundCreate(app, key(),
                Collections.singletonMap(paymentId, "400.00"), "400.00");
        Long refundId = num(refundVo.get("id"));
        List<FundReconciliationDO> before = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, refundId)
                .eq(FundReconciliationDO::getType, "RECEIVABLE"));
        assertEquals(1, before.size(), "退款大于未结归还额应生成一条 RECEIVABLE 对账");
        FundReconciliationDO rec = before.get(0);
        assertEquals("OPEN", rec.getStatus());
        assertMoney("400.00", rec.getAmount());

        Long returnId = idOf(returnCreate(PAYER, voucher(PAYER), key(), "400.00", paymentId));
        int ledgerBefore = count("foray_procurement_fund_ledger");
        String idem = "aud10-" + KEY_SEQ.incrementAndGet();
        as(FIN);
        Map<String, Object> confirmed = returnService.confirm(returnId, body("idempotencyKey", idem));
        assertEquals("CONFIRMED", confirmed.get("status"));

        FundReconciliationDO after = reconciliationMapper.selectByIdAndTenant(rec.getId(), 1L);
        assertEquals("RESOLVED", after.getStatus(), "应退确认后该付款人 R 归零，OPEN RECEIVABLE 应自动解决");
        assertEquals("AUTO", after.getResolution());
        assertEquals(FIN, after.getResolvedBy(), "自动解决的经办人应为触发确认的财务");
        assertNotNull(after.getResolveTime());
        // 只新增一条 RECEIVABLE_RETURN_CONFIRMED 确认流水；自动对账解决不二次入账
        assertEquals(ledgerBefore + 1, count("foray_procurement_fund_ledger"),
                "确认只应新增一条返还确认流水");
        assertEquals(1, count("foray_procurement_fund_ledger WHERE biz_type='RECEIVABLE_RETURN_CONFIRMED' AND receivable_return_id=" + returnId));
        assertEquals(0, count("foray_procurement_fund_ledger WHERE biz_type='RECONCILE_RESOLVED'"),
                "自动解决对账不得写入 RECONCILE_RESOLVED 流水（不二次入账）");

        // 同 key 幂等重放：返回同一 VO，不新增流水，不重复迁移
        Map<String, Object> replay = returnService.confirm(returnId, body("idempotencyKey", idem));
        assertEquals(returnId, num(replay.get("id")));
        assertEquals(ledgerBefore + 1, count("foray_procurement_fund_ledger"), "幂等重放不得新增流水");
        assertEquals("RESOLVED", reconciliationMapper.selectByIdAndTenant(rec.getId(), 1L).getStatus());
        assertEquals("AUTO", reconciliationMapper.selectByIdAndTenant(rec.getId(), 1L).getResolution());

        // 新 key 再次确认：状态冲突，不二次入账
        Exception ex = null;
        try {
            returnService.confirm(returnId, body("idempotencyKey", "aud10-dup-" + KEY_SEQ.incrementAndGet()));
        } catch (Exception e) {
            ex = e;
        }
        assertNotNull(ex);
        assertTrue(ex instanceof ServiceException, "期望 ServiceException 实际 " + ex);
        assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_STATUS_CONFLICT.getCode(),
                ((ServiceException) ex).getCode());
        assertEquals(ledgerBefore + 1, count("foray_procurement_fund_ledger"), "重复确认失败不得新增流水");
        assertCheckOk(app);
    }

    @Test
    void aud10_multiPaymentHeader_resolvesEachPaymentReceivable_once() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "500.00", "500.00");
        List<Long> pids = paymentIds(purchaseVo);
        assertEquals(2, pids.size());
        for (Long pid : pids) {
            repayConfirm(repayCreate(PAYER, pid, "500.00"));
        }
        Map<Long, String> alloc = new LinkedHashMap<>();
        alloc.put(pids.get(0), "200.00");
        alloc.put(pids.get(1), "200.00");
        Map<String, Object> refundVo = refundCreate(app, key(), alloc, "400.00");
        Long refundId = num(refundVo.get("id"));
        List<FundReconciliationDO> recs = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, refundId)
                .eq(FundReconciliationDO::getType, "RECEIVABLE"));
        assertEquals(2, recs.size(), "两笔支付各自形成一条 RECEIVABLE 对账");
        for (FundReconciliationDO rec : recs) {
            assertEquals("OPEN", rec.getStatus());
            assertMoney("200.00", rec.getAmount());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (Long pid : pids) {
            items.add(body("paymentId", pid, "amount", new BigDecimal("200.00")));
        }
        Long returnId = idOf(returnCreateRaw(PAYER, voucher(PAYER), key(), items, "400.00"));
        int ledgerBefore = count("foray_procurement_fund_ledger");
        as(FIN);
        Map<String, Object> confirmed = returnConfirm(returnId, key());
        assertEquals("CONFIRMED", confirmed.get("status"));
        assertEquals(ledgerBefore + 2, count("foray_procurement_fund_ledger"),
                "两个 item 应各新增一条确认流水");
        assertEquals(2, count("foray_procurement_fund_ledger WHERE biz_type='RECEIVABLE_RETURN_CONFIRMED' AND receivable_return_id=" + returnId));
        assertEquals(0, count("foray_procurement_fund_ledger WHERE biz_type='RECONCILE_RESOLVED'"));
        for (FundReconciliationDO rec : recs) {
            FundReconciliationDO after = reconciliationMapper.selectByIdAndTenant(rec.getId(), 1L);
            assertEquals("RESOLVED", after.getStatus(), "两笔支付的 RECEIVABLE 都应自动解决");
            assertEquals("AUTO", after.getResolution());
            assertEquals(FIN, after.getResolvedBy());
            assertEquals(rec.getId(), after.getId());
        }
        assertCheckOk(app);
    }

    @Test
    void aud15_fullRefundAndFullReversalAreDistinct_paymentReverseUnreachableWithRefund() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "1000.00", "200.00");
        List<Long> pids = paymentIds(purchaseVo);
        Long p1 = pids.get(0);
        Long p2 = pids.get(1);
        // p1：确认归还 1000 → 全额退款 1000（净=0 但已确认 1000，R0=1000，R=1000）
        repayConfirm(repayCreate(PAYER, p1, "1000.00"));
        refundCreate(app, key(), Collections.singletonMap(p1, "1000.00"), "1000.00");
        as(FIN);
        Map<String, Object> row1 = statsService.advanceGet(p1);
        assertMoney("0.00", row1.get("netAmount"));
        assertEquals("receivable", row1.get("status"), "全额退款≠全冲销：净额为 0 但仍有应收 R=1000，应判 receivable");
        assertMoney("1000.00", row1.get("receivableAmount"));

        // p2：登记 200 后全额冲销 PAYMENT_REGISTERED 200 → eff=0，才判 reversed
        FundLedgerDO entry = singleEntry("PAYMENT_REGISTERED", p2);
        Map<String, Object> rev = reverse(key(), entry.getId(), "200.00");
        assertNotNull(rev.get("id"));
        Map<String, Object> row2 = statsService.advanceGet(p2);
        assertMoney("0.00", row2.get("effectiveAmount"));
        assertEquals("reversed", row2.get("status"), "全额冲销（eff=0）应判 reversed");
        assertMoney("0.00", row2.get("receivableAmount"));

        // 不可达反证：对带全额退款的 p1 反向 PAYMENT_REGISTERED 1000 必须被冲突拒绝，eff 保持 1000
        FundLedgerDO entry1 = singleEntry("PAYMENT_REGISTERED", p1);
        as(FIN);
        Exception ex = null;
        try {
            ledgerService.reverse(body("idempotencyKey", key(), "entryId", entry1.getId(),
                    "amount", new BigDecimal("1000.00"), "reason", "不可达反证"));
        } catch (Exception e) {
            ex = e;
        }
        assertNotNull(ex, "带退款/归还确认的支付不得反向登记流水");
        assertTrue(ex instanceof ServiceException, "期望 ServiceException 实际 " + ex);
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_CONFLICT.getCode(), ((ServiceException) ex).getCode());
        assertMoney("0.00", paymentMapper.selectByIdAndTenant(p1, 1L).getReversedAmount());
        assertEquals("receivable", statsService.advanceGet(p1).get("status"));

        // 已全额冲销的 p2 再次冲销同一登记流水：冲突拒绝，reversedAmount 不叠加
        Exception ex2 = null;
        try {
            ledgerService.reverse(body("idempotencyKey", key(), "entryId", entry.getId(),
                    "amount", new BigDecimal("100.00"), "reason", "重复冲销"));
        } catch (Exception e) {
            ex2 = e;
        }
        assertNotNull(ex2);
        assertTrue(ex2 instanceof ServiceException, "期望 ServiceException 实际 " + ex2);
        assertEquals(ErrorCodeConstants.FUND_LEDGER_REVERSE_EXCEEDS.getCode(), ((ServiceException) ex2).getCode(),
                "已全额冲销后剩余可冲销额为 0，再冲必须被拒绝");
        assertMoney("200.00", paymentMapper.selectByIdAndTenant(p2, 1L).getReversedAmount());
        assertEquals("reversed", statsService.advanceGet(p2).get("status"));
        assertCheckOk(app);
    }

    @Test
    void aud10_confirmRollback_onSecondPaymentConflict_leavesHeaderAndLedgerUntouched() {
        Long app = newApplication();
        Map<String, Object> purchaseVo = registerPayments(app, PAYER, "500.00", "500.00");
        List<Long> pids = paymentIds(purchaseVo);
        Long p1 = pids.get(0);
        Long p2 = pids.get(1);
        for (Long pid : pids) {
            repayConfirm(repayCreate(PAYER, pid, "500.00"));
        }
        Map<Long, String> alloc = new LinkedHashMap<>();
        alloc.put(p1, "200.00");
        alloc.put(p2, "200.00");
        Map<String, Object> refundVo = refundCreate(app, key(), alloc, "400.00");
        Long refundId = num(refundVo.get("id"));
        List<FundReconciliationDO> recs = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, refundId)
                .eq(FundReconciliationDO::getType, "RECEIVABLE"));
        assertEquals(2, recs.size());

        // H1 先创建：p1=200 + p2=200；创建时两笔 R0 都是 200，inFlight=0，均可用
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(body("paymentId", p1, "amount", new BigDecimal("200.00")));
        items.add(body("paymentId", p2, "amount", new BigDecimal("200.00")));
        Long h1 = idOf(returnCreateRaw(PAYER, voucher(PAYER), key(), items, "400.00"));

        // 之后冲销 p2 的还款确认 500：p2 的 c=0 → R0=0，而 H1 对 p2 的 inFlight 仍为 200
        FundLedgerDO repayEntry2 = singleEntry("REPAYMENT_CONFIRMED", p2);
        as(FIN);
        ledgerService.reverse(body("idempotencyKey", key(), "entryId", repayEntry2.getId(),
                "amount", new BigDecimal("500.00"), "reason", "回滚场景：回收 p2 的确认额"));
        int ledgerBefore = count("foray_procurement_fund_ledger");

        // H1 确认：p1 项校验通过、p2 项 lnFlight=200 > R0=0 → 整单应回滚
        as(FIN);
        Exception ex = null;
        try {
            returnService.confirm(h1, body("idempotencyKey", key()));
        } catch (Exception e) {
            ex = e;
        }
        assertNotNull(ex, "p2 超出 R0 应拒绝整单确认");
        assertTrue(ex instanceof ServiceException, "期望 ServiceException 实际 " + ex);
        assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_CONFLICT.getCode(), ((ServiceException) ex).getCode());
        assertEquals("PENDING_CONFIRM", returnService.getVO(h1).get("status"), "失败确认后 H1 应保持待确认");
        assertEquals(0, count("foray_procurement_fund_ledger WHERE receivable_return_id=" + h1
                        + " AND biz_type='RECEIVABLE_RETURN_CONFIRMED'"),
                "失败确认不得留下任何确认流水");
        assertEquals(ledgerBefore, count("foray_procurement_fund_ledger"));
        assertEquals(0, count("foray_procurement_receivable_return_item WHERE return_id=" + h1 + " AND confirmed_amount <> 0"),
                "失败确认不得写入 item 的 confirmedAmount");
        // p2 的 RECEIVABLE 因 c 归零而 R=0，已在冲销时自动解决；p1 的对账仍未解决且 H1 失败不影响它
        Map<Long, FundReconciliationDO> byPay = new LinkedHashMap<>();
        for (FundReconciliationDO rec : recs) {
            byPay.put(rec.getPaymentId(), rec);
        }
        assertEquals("RESOLVED", reconciliationMapper.selectByIdAndTenant(byPay.get(p2).getId(), 1L).getStatus());
        assertEquals("OPEN", reconciliationMapper.selectByIdAndTenant(byPay.get(p1).getId(), 1L).getStatus());
    }

    @Test
    void aud14_repaymentHandler_pageUnion_andGetSameAuthority_withTenantScope() {
        // RA：经办 HANDLER、付款人 PAYER；RB：经办 HANDLER2、付款人 HANDLER；RC：经办 HANDLER2、付款人 PAYER
        Long appA = newApplication(PAYER);
        Long pA = paymentIds(registerPayments(appA, PAYER, "1000.00")).get(0);
        Long rA = repayCreateAs(HANDLER, PAYER, pA, "300.00");
        Long rC = repayCreateAs(HANDLER2, PAYER, pA, "100.00");
        Long appB = newApplication(HANDLER);
        Long pH = paymentIds(registerPayments(appB, HANDLER, "500.00")).get(0);
        Long rB = repayCreateAs(HANDLER2, HANDLER, pH, "200.00");

        // 经办 HANDLER：自己经办(RA) ∪ 自己付款(RB) = 2，RC 不可见
        as(HANDLER);
        PageResult<Map<String, Object>> pageH = repaymentService.page(null, null, null, null, null, null, 1, 10);
        assertEquals(2L, pageH.getTotal(), "经办列表应为“自己经办”∪“自己是付款人”");
        java.util.Set<Long> idsH = new java.util.HashSet<>();
        for (Map<String, Object> row : pageH.getList()) idsH.add(num(row.get("id")));
        assertEquals(java.util.Set.of(rA, rB), idsH);
        // 分页不丢记录、不重复：size=1 两页并集仍为 2
        PageResult<Map<String, Object>> pg1 = repaymentService.page(null, null, null, null, null, null, 1, 1);
        PageResult<Map<String, Object>> pg2 = repaymentService.page(null, null, null, null, null, null, 2, 1);
        assertEquals(2L, pg1.getTotal());
        assertEquals(2L, pg2.getTotal());
        assertEquals(1, pg1.getList().size());
        assertEquals(1, pg2.getList().size());
        java.util.Set<Long> paged = new java.util.HashSet<>();
        paged.add(num(pg1.getList().get(0).get("id")));
        paged.add(num(pg2.getList().get(0).get("id")));
        assertEquals(java.util.Set.of(rA, rB), paged);
        // 详情与列表同权：经办可见自己付款的 RB，不可见他单 RC
        assertEquals(rA, num(repaymentService.get(rA).get("id")));
        assertEquals(rB, num(repaymentService.get(rB).get("id")));
        assertThrows(AccessDeniedException.class, () -> repaymentService.get(rC),
                "经办不得查看既非自己经办也非自己付款的详情");

        // 另一经办 HANDLER2：RB、RC = 2，RA 不可见
        as(HANDLER2);
        PageResult<Map<String, Object>> pageH2 = repaymentService.page(null, null, null, null, null, null, 1, 10);
        assertEquals(2L, pageH2.getTotal());
        java.util.Set<Long> idsH2 = new java.util.HashSet<>();
        for (Map<String, Object> row : pageH2.getList()) idsH2.add(num(row.get("id")));
        assertEquals(java.util.Set.of(rB, rC), idsH2);
        assertThrows(AccessDeniedException.class, () -> repaymentService.get(rA));

        // 付款人 PAYER（也有 create 权限，按经办范围）：RA、RC = 2，RB 不可见
        as(PAYER);
        PageResult<Map<String, Object>> pageP = repaymentService.page(null, null, null, null, null, null, 1, 10);
        assertEquals(2L, pageP.getTotal());
        java.util.Set<Long> idsP = new java.util.HashSet<>();
        for (Map<String, Object> row : pageP.getList()) idsP.add(num(row.get("id")));
        assertEquals(java.util.Set.of(rA, rC), idsP);
        assertThrows(AccessDeniedException.class, () -> repaymentService.get(rB));
        // 显式按他人过滤参数只能在范围内收窄，不能越权扩张：HANDLER 传 payerUserId=PAYER 只得到 RA
        as(HANDLER);
        PageResult<Map<String, Object>> narrowed = repaymentService.page(PAYER, null, null, null, null, null, 1, 10);
        assertEquals(1L, narrowed.getTotal());
        assertEquals(rA, num(narrowed.getList().get(0).get("id")));
        as(PAYER);

        // 无关用户（另租户身份）看不到任何记录（t28：按不存在处理，不泄露存在性）
        asTenant(OTHER, 2L);
        assertEquals(0L, repaymentService.page(null, null, null, null, null, null, 1, 10).getTotal());
        ServiceException crossRepay = assertThrows(ServiceException.class, () -> repaymentService.get(rA));
        assertEquals(ErrorCodeConstants.FUND_REPAYMENT_NOT_EXISTS.getCode(), crossRepay.getCode());

        // 财务：全部可见
        as(FIN);
        assertEquals(3L, repaymentService.page(null, null, null, null, null, null, 1, 10).getTotal());
        assertEquals(rA, num(repaymentService.get(rA).get("id")));
        assertEquals(rB, num(repaymentService.get(rB).get("id")));
        assertEquals(rC, num(repaymentService.get(rC).get("id")));
    }

    @Test
    void finance1380_splitPayments_splitRefundsAndReversal_summaryMySummaryStatsConsistent() {
        // G1：1380 = 800 个人 A + 380 个人 B + 200 公共
        Long app = newApplication(PAYER);
        Map<String, Object> pv = registerPurchase(app, PAYER, PAYER, FundConstants.PAY_MIXED,
                Arrays.asList(payLine(FundConstants.SOURCE_PERSONAL, PAYER, "800.00"),
                        payLine(FundConstants.SOURCE_PERSONAL, PAYER2, "380.00"),
                        payLine(FundConstants.SOURCE_PUBLIC, null, "200.00")), "1380.00");
        List<Long> pids = paymentIds(pv);
        assertEquals(3, pids.size());
        Long pA = pids.get(0);
        Long pB = pids.get(1);

        as(FIN);
        Map<String, Object> s1 = statsService.summary(dateRange());
        assertMoney("1380.00", s1.get("purchasePaidTotal"));
        assertMoney("0.00", s1.get("refundTotal"));
        assertMoney("1380.00", s1.get("netSpendTotal"));
        assertMoney("1180.00", s1.get("personalPaidTotal"));
        assertMoney("1180.00", s1.get("personalNetAdvanceTotal"));
        assertMoney("200.00", s1.get("publicNetSpendTotal"));
        assertMoney("1180.00", s1.get("teamOutstandingTotal"));
        assertMoney("0.00", s1.get("teamReceivableTotal"));

        as(PAYER);
        Map<String, Object> allViewsA1 = statsService.mySummary();
        assertMoney("800.00", allViewsA1.get("totalPaid"));
        assertMoney("0.00", allViewsA1.get("refundTotal"));
        assertMoney("800.00", allViewsA1.get("netAdvance"));
        assertMoney("0.00", allViewsA1.get("confirmedReturnedAmount"));
        assertMoney("800.00", allViewsA1.get("pendingReturnAmount"));
        assertMoney("0.00", allViewsA1.get("receivableAmount"));
        assertEquals(1, ((Number) allViewsA1.get("unsettledCount")).intValue());
        as(PAYER2);
        Map<String, Object> allViewsB1 = statsService.mySummary();
        assertMoney("380.00", allViewsB1.get("totalPaid"));
        assertMoney("380.00", allViewsB1.get("netAdvance"));
        assertMoney("380.00", allViewsB1.get("pendingReturnAmount"));

        // G2：经办 HANDLER 为 A 创建归还 300，A 本人确认
        Long rid = repayCreateAs(HANDLER, PAYER, pA, "300.00");
        repayConfirmAs(PAYER, rid);
        as(FIN);
        Map<String, Object> s2 = statsService.summary(dateRange());
        assertMoney("300.00", s2.get("confirmedReturnedTotal"));
        assertMoney("880.00", s2.get("teamOutstandingTotal"));
        as(PAYER);
        Map<String, Object> msA2 = statsService.mySummary();
        assertMoney("800.00", msA2.get("netAdvance"));
        assertMoney("300.00", msA2.get("confirmedReturnedAmount"));
        assertMoney("500.00", msA2.get("pendingReturnAmount"));
        assertEquals(1, ((Number) msA2.get("unsettledCount")).intValue());

        // G3：退款 100 给 A
        refundCreate(app, key(), Collections.singletonMap(pA, "100.00"), "100.00");
        as(FIN);
        Map<String, Object> s3 = statsService.summary(dateRange());
        assertMoney("100.00", s3.get("refundTotal"));
        assertMoney("1280.00", s3.get("netSpendTotal"));
        assertMoney("1080.00", s3.get("personalNetAdvanceTotal"));
        assertMoney("780.00", s3.get("teamOutstandingTotal"));
        as(PAYER);
        Map<String, Object> msA3 = statsService.mySummary();
        assertMoney("100.00", msA3.get("refundTotal"));
        assertMoney("700.00", msA3.get("netAdvance"));
        assertMoney("300.00", msA3.get("confirmedReturnedAmount"));
        assertMoney("400.00", msA3.get("pendingReturnAmount"));

        // G4：分账退款 A 60 + B 40
        Map<Long, String> alloc = new LinkedHashMap<>();
        alloc.put(pA, "60.00");
        alloc.put(pB, "40.00");
        Map<String, Object> split = refundCreate(app, key(), alloc, "100.00");
        assertNotNull(split.get("id"));
        as(FIN);
        Map<String, Object> s4 = statsService.summary(dateRange());
        assertMoney("200.00", s4.get("refundTotal"));
        assertMoney("1180.00", s4.get("netSpendTotal"));
        assertMoney("980.00", s4.get("personalNetAdvanceTotal"));
        assertMoney("680.00", s4.get("teamOutstandingTotal"));
        as(PAYER);
        Map<String, Object> msA4 = statsService.mySummary();
        assertMoney("160.00", msA4.get("refundTotal"));
        assertMoney("640.00", msA4.get("netAdvance"));
        assertMoney("340.00", msA4.get("pendingReturnAmount"));
        as(PAYER2);
        Map<String, Object> msB4 = statsService.mySummary();
        assertMoney("40.00", msB4.get("refundTotal"));
        assertMoney("340.00", msB4.get("netAdvance"));
        assertMoney("340.00", msB4.get("pendingReturnAmount"));

        // G5：冲销 A 的分账退款 20（最新一条 REFUND_REGISTERED）
        List<FundLedgerDO> refundEntries = ledgerMapper.selectList(new LambdaQueryWrapper<FundLedgerDO>()
                .eq(FundLedgerDO::getBizType, "REFUND_REGISTERED")
                .eq(FundLedgerDO::getPaymentId, pA)
                .orderByDesc(FundLedgerDO::getId));
        assertFalse(refundEntries.isEmpty(), "A 应有退款登记流水");
        as(FIN);
        reverse(key(), refundEntries.get(0).getId(), "20.00");
        as(FIN);
        Map<String, Object> s5 = statsService.summary(dateRange());
        assertMoney("180.00", s5.get("refundTotal"));
        assertMoney("1200.00", s5.get("netSpendTotal"));
        assertMoney("1000.00", s5.get("personalNetAdvanceTotal"));
        assertMoney("700.00", s5.get("teamOutstandingTotal"));
        assertMoney("300.00", s5.get("confirmedReturnedTotal"));
        assertMoney("0.00", s5.get("teamReceivableTotal"));

        as(PAYER);
        Map<String, Object> msA5 = statsService.mySummary();
        assertMoney("800.00", msA5.get("totalPaid"));
        assertMoney("140.00", msA5.get("refundTotal"));
        assertMoney("660.00", msA5.get("netAdvance"));
        assertMoney("300.00", msA5.get("confirmedReturnedAmount"));
        assertMoney("360.00", msA5.get("pendingReturnAmount"));
        assertMoney("0.00", msA5.get("receivableAmount"));
        as(PAYER2);
        Map<String, Object> msB5 = statsService.mySummary();
        assertMoney("380.00", msB5.get("totalPaid"));
        assertMoney("40.00", msB5.get("refundTotal"));
        assertMoney("340.00", msB5.get("netAdvance"));
        assertMoney("340.00", msB5.get("pendingReturnAmount"));

        // 支付行视图与统计/本人汇总一致
        as(FIN);
        Map<String, Object> rowA = statsService.advanceGet(pA);
        assertMoney("800.00", rowA.get("effectiveAmount"));
        assertMoney("140.00", rowA.get("refundAmount"));
        assertMoney("660.00", rowA.get("netAmount"));
        assertMoney("300.00", rowA.get("confirmedReturnedAmount"));
        assertMoney("360.00", rowA.get("outstandingAmount"));
        Map<String, Object> rowB = statsService.advanceGet(pB);
        assertMoney("340.00", rowB.get("netAmount"));
        assertMoney("340.00", rowB.get("outstandingAmount"));

        // A 的本人垫付列表只含自己的 800 行（不含 B 的 380 与公共 200）
        as(PAYER);
        PageResult<Map<String, Object>> mp = statsService.myPage(new LinkedHashMap<>(), 1, 10);
        assertEquals(1L, mp.getTotal());
        assertEquals(pA, num(mp.getList().get(0).get("paymentId")));
        assertCheckOk(app);
    }

    // ==================== G9：应退作废真实财务授权（权限 + 25701，对象查询/幂等重放前拒绝） ====================

    @Test
    void g9_voidReturn_menuOnlyNonFinance_rejectedBeforeLookupAndLeavesLedgerUnchanged() {
        Long app = newApplication();
        Map<String, Object> pv = registerPayments(app, PAYER, "500.00");
        Long paymentId = paymentIds(pv).get(0);
        repayConfirm(repayCreate(PAYER, paymentId, "500.00"));
        refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");
        Long h = idOf(returnCreate(PAYER, voucher(PAYER), key(), "300.00", paymentId));

        int ledgerBefore = count("foray_procurement_fund_ledger");
        int idemBefore = count("foray_procurement_fund_idempotency WHERE operator_id = " + MENU_VOID);

        // 仅菜单权限（P_VOID + P_QUERY）且非真实财务：存在记录也必须 403，不能进入对象查询
        as(MENU_VOID);
        assertThrows(AccessDeniedException.class,
                () -> returnService.voidReturn(h, body("idempotencyKey", key(), "reason", "越权作废")),
                "仅菜单非财务不得作废存在的应退返还");
        // 不存在记录同样在对象查询前 403，而不是返回“应退返还登记不存在”(1020000162)
        assertThrows(AccessDeniedException.class,
                () -> returnService.voidReturn(99999999L, body("idempotencyKey", key(), "reason", "越权作废")),
                "仅菜单非财务对不存在记录也应是 403");
        // 无任何权限（无 P_VOID、无财务角色）同样拒绝
        as(OTHER);
        assertThrows(AccessDeniedException.class,
                () -> returnService.voidReturn(h, body("idempotencyKey", key(), "reason", "无权限作废")));
        assertThrows(AccessDeniedException.class,
                () -> returnService.voidReturn(99999999L, body("idempotencyKey", key(), "reason", "无权限作废")));

        // 未发生对象查询后的任何写入：状态、流水、幂等占位均不变
        assertEquals("PENDING_CONFIRM", jdbc.queryForObject(
                "SELECT status FROM foray_procurement_receivable_return WHERE id = " + h, String.class));
        assertEquals(0, count("foray_procurement_fund_ledger WHERE receivable_return_id = " + h
                + " AND biz_type = 'RECEIVABLE_RETURN_VOIDED'"));
        assertEquals(ledgerBefore, count("foray_procurement_fund_ledger"));
        assertEquals(0, count("foray_procurement_fund_idempotency WHERE operator_id = " + MENU_VOID));
        assertEquals(idemBefore, 0);
    }

    @Test
    void g9_voidReturn_financeVoidsIdempotently_roleLostReplayRejected_tenantBoundaryKept() {
        Long app = newApplication();
        Map<String, Object> pv = registerPayments(app, PAYER, "500.00");
        Long paymentId = paymentIds(pv).get(0);
        repayConfirm(repayCreate(PAYER, paymentId, "500.00"));
        refundCreate(app, key(), Collections.singletonMap(paymentId, "300.00"), "300.00");

        // 财务有权限（P_VOID + 25701）：合法作废，同键同体重放幂等、不二次落账
        Long h1 = idOf(returnCreate(PAYER, voucher(PAYER), key(), "300.00", paymentId));
        as(FIN);
        String finKey = "g9-fin-" + KEY_SEQ.incrementAndGet();
        Map<String, Object> first = returnService.voidReturn(h1, body("idempotencyKey", finKey, "reason", "财务合法作废"));
        assertEquals("VOIDED", first.get("status"));
        assertEquals(1, count("foray_procurement_fund_ledger WHERE receivable_return_id = " + h1
                + " AND biz_type = 'RECEIVABLE_RETURN_VOIDED'"));
        int ledgerAfterVoid = count("foray_procurement_fund_ledger");
        Map<String, Object> replay = returnService.voidReturn(h1, body("idempotencyKey", finKey, "reason", "财务合法作废"));
        assertEquals(num(first.get("id")), num(replay.get("id")));
        assertEquals("VOIDED", replay.get("status"));
        assertEquals(ledgerAfterVoid, count("foray_procurement_fund_ledger"));
        assertEquals(1, count("foray_procurement_fund_idempotency WHERE operator_id = " + FIN
                + " AND biz_domain = 'RECEIVABLE_RETURN_VOID' AND request_key = '" + finKey + "'"));

        // 菜单用户被临时授予真实财务角色：可合法作废
        Long h2 = idOf(returnCreate(PAYER, voucher(PAYER), key(), "300.00", paymentId));
        String roleKey = "g9-role-" + KEY_SEQ.incrementAndGet();
        int ledgerBeforeRoleVoid = count("foray_procurement_fund_ledger");
        try {
            TestConfig.FINANCE_ROLE_USERS.add(MENU_VOID);
            as(MENU_VOID);
            Map<String, Object> v2 = returnService.voidReturn(h2, body("idempotencyKey", roleKey, "reason", "授权作废"));
            assertEquals("VOIDED", v2.get("status"));
            assertEquals(ledgerBeforeRoleVoid + 1, count("foray_procurement_fund_ledger"));

            // 角色回收后同键同体重放：必须在幂等重放前 403，且不再落账
            TestConfig.FINANCE_ROLE_USERS.remove(MENU_VOID);
            int ledgerAfterRoleVoid = count("foray_procurement_fund_ledger");
            assertThrows(AccessDeniedException.class,
                    () -> returnService.voidReturn(h2, body("idempotencyKey", roleKey, "reason", "授权作废")),
                    "角色回收后同键重放也必须在幂等重放前 403");
            assertEquals(ledgerAfterRoleVoid, count("foray_procurement_fund_ledger"));
            assertEquals("VOIDED", jdbc.queryForObject(
                    "SELECT status FROM foray_procurement_receivable_return WHERE id = " + h2, String.class));
            assertThrows(AccessDeniedException.class,
                    () -> returnService.voidReturn(h2, body("idempotencyKey", key(), "reason", "授权作废")),
                    "无权新键也必须 403");
        } finally {
            TestConfig.FINANCE_ROLE_USERS.remove(MENU_VOID);
        }

        // 租户边界保留：tenant 2 的财务不能作废 tenant 1 的待确认应退，且不落账
        Long h3 = idOf(returnCreate(PAYER, voucher(PAYER), key(), "300.00", paymentId));
        int ledgerBeforeCross = count("foray_procurement_fund_ledger");
        asTenant(FIN, 2L);
        ServiceException ex = assertThrows(ServiceException.class,
                () -> returnService.voidReturn(h3, body("idempotencyKey", key(), "reason", "跨租户作废")));
        assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), ex.getCode());
        assertEquals("PENDING_CONFIRM", jdbc.queryForObject(
                "SELECT status FROM foray_procurement_receivable_return WHERE id = " + h3, String.class));
        assertEquals(0, count("foray_procurement_fund_ledger WHERE receivable_return_id = " + h3
                + " AND biz_type = 'RECEIVABLE_RETURN_VOIDED'"));
        assertEquals(ledgerBeforeCross, count("foray_procurement_fund_ledger"));
    }

    // ==================== 夹具与断言辅助 ====================

    private static Map<String, Object> repaymentVO(Long rid) {
        as(FIN);
        return repaymentService.getVO(rid);
    }

    private static Map<String, Object> repItemVO(Long rid) {
        as(FIN);
        return castList(repaymentService.getVO(rid).get("items")).get(0);
    }

    private static Long repItemId(Long rid) {
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>()
                .eq(FundRepaymentItemDO::getRepaymentId, rid));
        assertEquals(1, items.size());
        return items.get(0).getId();
    }

    private static FundReconciliationDO singleRefundConflict(Long refundId) {
        List<FundReconciliationDO> rows = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>()
                .eq(FundReconciliationDO::getRefundId, refundId)
                .eq(FundReconciliationDO::getType, FundConstants.REFUND_CONFLICT));
        assertEquals(1, rows.size(), "期望一条 REFUND_CONFLICT 记录，实际 " + rows.size());
        return rows.get(0);
    }

    private static Long newApplication() {
        return newApplication(PAYER);
    }

    private static Long newApplication(Long startUser) {
        ProcurementApplicationDO app = ProcurementApplicationDO.builder()
                .applicationNo("IT-" + KEY_SEQ.incrementAndGet())
                .season("2027")
                .category1("标准件")
                .totalAmount(new BigDecimal("100000.00"))
                .businessStatus(3)
                .startUserId(startUser)
                .build();
        applicationMapper.insert(app);
        return app.getId();
    }

    private static Map<String, Object> registerPayments(Long applicationId, Long actor, String... amounts) {
        as(actor);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicationId", applicationId);
        body.put("purchaserUserId", actor);
        body.put("purchaseDate", LocalDate.now().toString());
        body.put("payMethod", FundConstants.SOURCE_PERSONAL);
        List<Map<String, Object>> pays = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (String amt : amounts) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("sourceType", FundConstants.SOURCE_PERSONAL);
            p.put("amount", new BigDecimal(amt));
            p.put("payerUserId", actor);
            p.put("paidAt", LocalDate.now() + " 09:30:00");
            pays.add(p);
            total = total.add(new BigDecimal(amt));
        }
        body.put("payments", pays);
        body.put("actualAmount", total);
        return purchaseService.register(key(), body);
    }

    /** 单条支付行；PUBLIC 不允许带付款人。 */
    private static Map<String, Object> payLine(String sourceType, Long payerUserId, String amount) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("sourceType", sourceType);
        p.put("amount", new BigDecimal(amount));
        if (payerUserId != null) {
            p.put("payerUserId", payerUserId);
        }
        p.put("paidAt", LocalDate.now() + " 09:30:00");
        return p;
    }

    /** 通用采购支付登记：actor 为登记人，purchaser 为实际采购人，payments 为显式分账行。 */
    private static Map<String, Object> registerPurchase(Long applicationId, Long actor, Long purchaserUserId,
                                                        String payMethod, List<Map<String, Object>> pays, String actualAmount) {
        as(actor);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicationId", applicationId);
        body.put("purchaserUserId", purchaserUserId);
        body.put("purchaseDate", LocalDate.now().toString());
        body.put("payMethod", payMethod);
        body.put("payments", pays);
        body.put("actualAmount", new BigDecimal(actualAmount));
        return purchaseService.register(key(), body);
    }

    private static List<Long> paymentIds(Map<String, Object> purchaseVo) {
        List<Long> out = new ArrayList<>();
        for (Map<String, Object> p : castList(purchaseVo.get("payments"))) {
            out.add(num(p.get("paymentId")));
        }
        return out;
    }

    private static Long repayCreate(Long payer, Long paymentId, String amount) {
        return repayCreateAs(payer, payer, paymentId, amount);
    }

    /** 由 handlerActor 经办（repayment:create）为 payer 创建归还登记；handler 与 payer 可不同。 */
    private static Long repayCreateAs(Long handlerActor, Long payer, Long paymentId, String amount) {
        as(handlerActor);
        Map<String, Object> item = body("paymentId", paymentId, "amount", new BigDecimal(amount));
        Map<String, Object> b = body("payerUserId", payer, "repaymentDate", LocalDate.now().toString(),
                "totalAmount", new BigDecimal(amount), "items", Collections.singletonList(item));
        return idOf(repaymentService.create(key(), b));
    }

    private static Map<String, Object> repayConfirm(Long rid) {
        return repayConfirmAs(PAYER, rid);
    }

    private static Map<String, Object> repayConfirmAs(Long payer, Long rid) {
        as(payer);
        return repaymentService.confirm(key(), body("repaymentId", rid));
    }

    private static Map<String, Object> cancelPurchase(Long actor, String idemKey, Long purchaseId) {
        as(actor);
        return purchaseService.cancel(idemKey, body("purchaseId", purchaseId, "reason", "并发取消回归"));
    }

    private static Map<String, Object> refundCreate(Long appId, String idemKey, Map<Long, String> allocs, String total) {
        as(FIN);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<Long, String> e : allocs.entrySet()) {
            list.add(body("paymentId", e.getKey(), "amount", new BigDecimal(e.getValue()),
                    "sourceType", FundConstants.SOURCE_PERSONAL));
        }
        Map<String, Object> b = body("idempotencyKey", idemKey, "applicationId", appId,
                "refundDate", LocalDate.now().toString(), "totalAmount", new BigDecimal(total),
                "reason", "并发回归退款", "allocations", list);
        return refundService.createRefund(b);
    }

    private static Map<String, Object> returnCreate(Long payer, Long voucherId, String idemKey, String amount, Long paymentId) {
        List<Map<String, Object>> items = Collections.singletonList(
                body("paymentId", paymentId, "amount", new BigDecimal(amount)));
        return returnCreateRaw(payer, voucherId, idemKey, items, amount);
    }

    private static Map<String, Object> returnCreateRaw(Long payer, Long voucherId, String idemKey,
                                                       List<Map<String, Object>> items, String total) {
        as(payer);
        Map<String, Object> b = body("idempotencyKey", idemKey, "payerUserId", payer,
                "returnDate", LocalDate.now().toString(), "totalAmount", new BigDecimal(total),
                "items", items, "voucherFileIds", Collections.singletonList(voucherId),
                "remark", "应退返还并发回归");
        return returnService.create(b);
    }

    private static Map<String, Object> returnConfirm(Long id, String idemKey) {
        as(FIN);
        return returnService.confirm(id, body("idempotencyKey", idemKey));
    }

    private static Map<String, Object> reverse(String idemKey, Long entryId, String amount) {
        as(FIN);
        return ledgerService.reverse(body("idempotencyKey", idemKey, "entryId", entryId,
                "amount", new BigDecimal(amount), "reason", "冲销并发回归"));
    }

    private static Long voucher(Long uploaderUserId) {
        FundVoucherDO v = FundVoucherDO.builder()
                .tenantId(CURRENT_TENANT)
                .fileUrl("https://files.example.test/it/" + KEY_SEQ.incrementAndGet() + ".pdf")
                .fileName("it-voucher.pdf")
                .contentType("application/pdf")
                .fileSize(1024L)
                .uploaderUserId(uploaderUserId)
                .uploaderName(uploaderUserId == FIN ? "财务" : "付款人")
                .build();
        voucherMapper.insert(v);
        return v.getId();
    }

    /** 构造 R0=refundAmount 的状态：支付 amount → 确认 amount → 退款 refundAmount。 */
    private static Long prepareReturnable(Long appId, String amount, String refundAmount) {
        Map<String, Object> purchaseVo = registerPayments(appId, PAYER, amount);
        Long paymentId = paymentIds(purchaseVo).get(0);
        repayConfirm(repayCreate(PAYER, paymentId, amount));
        refundCreate(appId, key(), Collections.singletonMap(paymentId, refundAmount), refundAmount);
        return paymentId;
    }

    private static Long repaymentHeaderIdOf(Long paymentId) {
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>()
                .eq(FundRepaymentItemDO::getPaymentId, paymentId));
        assertEquals(1, items.size());
        return items.get(0).getRepaymentId();
    }

    private static FundLedgerDO singleEntry(String bizType, Long paymentId) {
        List<FundLedgerDO> rows = ledgerMapper.selectList(new LambdaQueryWrapper<FundLedgerDO>()
                .eq(FundLedgerDO::getBizType, bizType)
                .eq(FundLedgerDO::getPaymentId, paymentId));
        assertEquals(1, rows.size(), "期望只有一条 " + bizType + " 流水，实际 " + rows.size());
        return rows.get(0);
    }

    private static void assertCheckOk(Long appId) {
        as(FIN);
        Map<String, Object> c = refundService.check(appId);
        assertEquals(Boolean.TRUE, c.get("ok"), "check 存在违规: " + c.get("violations"));
        assertTrue(castList(c.get("violations")).isEmpty(), "check 存在违规: " + c.get("violations"));
    }

    private static Map<String, Object> dateRange() {
        return body("startDate", LocalDate.now().toString(), "endDate", LocalDate.now().toString());
    }

    private static int count(String fromTableAndWhere) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + fromTableAndWhere, Integer.class);
        return n == null ? 0 : n;
    }

    // ==================== 并发与登录辅助 ====================

    private static void as(Long userId) {
        asTenant(userId, CURRENT_TENANT);
    }

    private static void asTenant(Long userId, Long tenantId) {
        LoginUser lu = new LoginUser();
        lu.setId(userId);
        lu.setTenantId(tenantId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(lu, null, Collections.emptyList()));
    }

    private static String key() {
        return "it-" + KEY_SEQ.incrementAndGet();
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static Long idOf(Map<String, Object> vo) {
        Object id = vo.get("id");
        if (id == null) {
            id = vo.get("returnId");
        }
        return num(id);
    }

    private static Long num(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        return Long.valueOf(String.valueOf(v));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static void assertMoney(String expected, Object actual) {
        assertNotNull(actual, "金额缺失");
        assertEquals(0, new BigDecimal(String.valueOf(actual)).compareTo(new BigDecimal(expected)),
                "期望 " + expected + "，实际 " + actual);
    }

    private static Object runOne(Callable<?> task) {
        try {
            return task.call();
        } catch (Throwable t) {
            return t;
        }
    }

    private static List<Object> runTogether(Callable<?>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch ready = new CountDownLatch(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        try {
            for (Callable<?> t : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return t.call();
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            List<Object> out = new ArrayList<>();
            for (Future<Object> f : futures) {
                try {
                    out.add(f.get(30, TimeUnit.SECONDS));
                } catch (TimeoutException e) {
                    out.add(new IllegalStateException("并发任务超时（疑似死锁/锁等待）"));
                } catch (ExecutionException e) {
                    out.add(e.getCause());
                }
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertAllSuccess(List<Object> results) {
        for (Object r : results) {
            assertFalse(r instanceof Throwable, "期望成功但抛出: " + r);
        }
    }

    private static void assertOneSuccessOneFailure(List<Object> results, int... allowedFailCodes) {
        long success = 0;
        for (Object r : results) {
            if (!(r instanceof Throwable)) {
                success++;
            } else {
                int code = failCode(r);
                boolean allowed = false;
                for (int c : allowedFailCodes) {
                    if (c == code) {
                        allowed = true;
                        break;
                    }
                }
                assertTrue(allowed, "非预期失败码 " + code + ": " + ((Throwable) r).getMessage());
            }
        }
        assertEquals(1L, success, "期望恰好一个成功，实际结果: " + results);
    }

    private static int failCode(Object result) {
        assertTrue(result instanceof Throwable, "期望失败但实际成功: " + result);
        Throwable t = (Throwable) result;
        if (t instanceof ServiceException) {
            return ((ServiceException) t).getCode();
        }
        throw new AssertionError("期望 ServiceException，实际 " + t.getClass().getName() + ": " + t.getMessage(), t);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> asMap(Object result) {
        assertFalse(result instanceof Throwable, "期望成功但抛出: " + result);
        return castMap(result);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object o) {
        return (List<Map<String, Object>>) o;
    }

    // ==================== 隔离 MySQL / DDL / Spring 装配 ====================

    static File resolveCnf() {
        String env = System.getenv("FORAY_FUND_IT_CNF");
        if (env != null && !env.isBlank()) {
            return new File(env.trim());
        }
        String prop = System.getProperty("foray.fund.it.cnf");
        if (prop != null && !prop.isBlank()) {
            return new File(prop.trim());
        }
        // F7：不再回落仓库内共享凭证（.dsh-tmp/.../creds/f6.cnf）；未显式提供即跳过。
        return null;
    }

    static String resolveDb() {
        String env = System.getenv(DB_ENV);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String prop = System.getProperty(DB_PROP);
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        return null;
    }

    /** 库名必须是合法标识符，且不得为共享/开发/系统库（显式传入也不行）。 */
    static void validateDedicatedDbName(String db) {
        if (db == null || !db.matches("[A-Za-z0-9_]{1,64}")) {
            throw new IllegalStateException("FORAY_FUND_IT_DB 不是合法的单库标识符，拒绝执行 DDL");
        }
        String lower = db.toLowerCase(java.util.Locale.ROOT);
        if (FORBIDDEN_DBS.contains(lower)) {
            throw new IllegalStateException("FORAY_FUND_IT_DB='" + db + "' 是共享/开发/系统库，禁止用于破坏性 DDL");
        }
        if (lower.contains("dev") || lower.contains("prod")) {
            throw new IllegalStateException("FORAY_FUND_IT_DB='" + db + "' 看起来是开发/生产库，禁止用于破坏性 DDL");
        }
    }

    /**
     * F13：DDL 前确认目标专用库为空。任何预存表（包括同名的 17 张资金表）都拒绝启动，
     * 且拒绝路径不执行任何 DDL/DELETE/DROP，预存对象保持不变。
     */
    static void ensureEmptyTargetSchema(String db, List<String> existingTables) {
        if (existingTables != null && !existingTables.isEmpty()) {
            throw new IllegalStateException("目标库 " + db + " 非空（已存在表 " + existingTables
                    + "），仅允许空专用库执行 DDL，拒绝启动且不清理预存对象");
        }
    }

    /** 仅清理本测试自己创建的 17 张资金表；调用前必须 dedicatedDb=true（启动前目标库已确认为空）。 */
    private static void dropOwnTables() {
        if (jdbc == null) {
            return;
        }
        for (String t : TABLES) {
            try {
                jdbc.execute("DROP TABLE IF EXISTS `" + t + "`");
            } catch (Exception ignored) {
                // 清理失败不影响测试结果
            }
        }
    }

    private static Path repoRoot() {
        Path p = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while (p != null && !Files.isRegularFile(p.resolve("sql/mysql/foray_procurement_finance.sql"))) {
            p = p.getParent();
        }
        if (p == null) {
            throw new IllegalStateException("无法定位仓库根目录（缺少 sql/mysql/foray_procurement_finance.sql）");
        }
        return p;
    }

    private static Properties loadCnf(File file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static String clean(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            s = s.substring(1, s.length() - 1);
        }
        return s;
    }

    /** 只从两个采购 SQL 脚本抽取 CREATE TABLE 语句，避免执行菜单/角色初始化语句。 */
    private static List<String> ddlStatements() throws IOException {
        List<String> out = new ArrayList<>();
        for (String path : new String[]{"sql/mysql/foray_procurement.sql", "sql/mysql/foray_procurement_finance.sql"}) {
            String sql = Files.readString(repoRoot().resolve(path), StandardCharsets.UTF_8);
            StringBuilder cur = null;
            for (String line : sql.split("\\R")) {
                String t = line.trim();
                if (cur == null) {
                    if (!t.startsWith("CREATE TABLE")) {
                        continue;
                    }
                    cur = new StringBuilder();
                }
                if (cur.length() > 0) {
                    cur.append('\n');
                }
                cur.append(line);
                if (t.endsWith(";")) {
                    String stmt = cur.toString().trim();
                    out.add(stmt.substring(0, stmt.length() - 1).trim());
                    cur = null;
                }
            }
            if (cur != null) {
                throw new IOException("未闭合的 CREATE TABLE 语句: " + path);
            }
        }
        return out;
    }

    /**
     * t28 / T12-F1：同一 LoginUser.id（以及同一 payer/handler）在 tenant 1 与 tenant 2 各有一份资金数据时，
     * 所有读路径只能看到当前租户数据，跨租户一律按“不存在”处理；列表/详情/导出/附件/指定/统计同口径。
     * 正常登录 tenantId=null 时按 ForayTenantResolver 回落到单组织租户 1；0/负租户被拒绝，绝不默认放行。
     */
    @Test
    void t28_f1_tenant_isolation_for_same_login_user_payer_and_handler() {
        long oldTenant = CURRENT_TENANT;
        try {
            // ---------- tenant 1：FIN/PAYER/HANDLER 与其他租户共用同一批登录 id ----------
            CURRENT_TENANT = 1L;
            Long app1 = newApplication();
            Map<String, Object> pv1 = registerPayments(app1, PAYER, "1000.00");
            Long purchase1 = num(pv1.get("id"));
            Long payment1 = paymentIds(pv1).get(0);
            Long repay1 = repayCreateAs(HANDLER, PAYER, payment1, "1000.00");
            repayConfirmAs(PAYER, repay1);
            refundCreate(app1, key(), Collections.singletonMap(payment1, "800.00"), "800.00");
            Long voucher1 = voucher(PAYER);
            Long return1 = idOf(returnCreate(PAYER, voucher1, key(), "500.00", payment1));
            as(FIN);
            purchaseService.designate(key(), body("applicationId", app1, "purchaserUserId", PAYER, "reason", "tenant1"));
            Long attach1 = voucher(DOWNLOADER);

            // ---------- tenant 2：同一批用户 id，另一套资金数据 ----------
            CURRENT_TENANT = 2L;
            Long app2 = newApplication();
            Map<String, Object> pv2 = registerPayments(app2, PAYER, "2500.00");
            Long purchase2 = num(pv2.get("id"));
            Long payment2 = paymentIds(pv2).get(0);
            Long repay2 = repayCreateAs(HANDLER, PAYER, payment2, "2500.00");
            repayConfirmAs(PAYER, repay2);
            refundCreate(app2, key(), Collections.singletonMap(payment2, "2000.00"), "2000.00");
            Long voucher2 = voucher(PAYER);
            Long return2 = idOf(returnCreate(PAYER, voucher2, key(), "900.00", payment2));
            as(FIN);
            purchaseService.designate(key(), body("applicationId", app2, "purchaserUserId", PAYER, "reason", "tenant2"));
            Long attach2 = voucher(DOWNLOADER);

            // ---------- tenant 1：本人/经办/财务/导出/附件均只见 tenant 1 ----------
            CURRENT_TENANT = 1L;
            as(PAYER);
            PageResult<Map<String, Object>> myRet1 = returnService.myPage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, myRet1.getTotal());
            assertEquals(return1, num(myRet1.getList().get(0).get("id")));
            ServiceException ex = assertThrows(ServiceException.class, () -> returnService.get(return2));
            assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), ex.getCode());
            assertNotNull(returnService.get(return1));
            PageResult<Map<String, Object>> myAdv1 = statsService.myPage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, myAdv1.getTotal());
            assertEquals(payment1, num(myAdv1.getList().get(0).get("paymentId")));
            assertEquals(Collections.singletonList(String.valueOf(payment1)),
                    csvColumn(statsService.myExport(new LinkedHashMap<>()), "paymentId"));
            as(HANDLER);
            PageResult<Map<String, Object>> handlerPage = repaymentService.page(null, null, null, null, null, null, 1, 100);
            assertEquals(1L, handlerPage.getTotal());
            assertEquals(repay1, num(handlerPage.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> repaymentService.get(repay2));
            assertEquals(ErrorCodeConstants.FUND_REPAYMENT_NOT_EXISTS.getCode(), ex.getCode());

            as(FIN);
            PageResult<Map<String, Object>> retPage1 = returnService.page(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, retPage1.getTotal());
            assertEquals(return1, num(retPage1.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> returnService.get(return2));
            assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), ex.getCode());
            PageResult<Map<String, Object>> repPage1 = repaymentService.page(null, null, null, null, null, null, 1, 100);
            assertEquals(1L, repPage1.getTotal());
            assertEquals(repay1, num(repPage1.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> repaymentService.get(repay2));
            assertEquals(ErrorCodeConstants.FUND_REPAYMENT_NOT_EXISTS.getCode(), ex.getCode());
            PageResult<Map<String, Object>> purPage1 = purchaseService.page(null, null, null, 1, 100);
            assertEquals(1L, purPage1.getTotal());
            assertEquals(purchase1, num(purPage1.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> purchaseService.get(purchase2));
            assertEquals(ErrorCodeConstants.FUND_PURCHASE_NOT_EXISTS.getCode(), ex.getCode());
            assertEquals(purchase1, num(purchaseService.get(purchase1).get("id")));
            assertNotNull(purchaseService.designationList(app1).get("current"));
            assertNull(purchaseService.designationList(app2).get("current"));
            assertTrue(castList(purchaseService.designationList(app2).get("history")).isEmpty());
            assertNull(purchaseService.activeDesignation(app2));
            PageResult<Map<String, Object>> advPage1 = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, advPage1.getTotal());
            assertEquals(payment1, num(advPage1.getList().get(0).get("paymentId")));
            ex = assertThrows(ServiceException.class, () -> statsService.advanceGet(payment2));
            assertEquals(ErrorCodeConstants.FUND_PAYMENT_NOT_EXISTS.getCode(), ex.getCode());
            assertEquals(Collections.singletonList(String.valueOf(payment1)),
                    csvColumn(statsService.advanceExport(new LinkedHashMap<>()), "paymentId"));
            as(DOWNLOADER);
            assertNotNull(attachmentService.download(attach1));
            ex = assertThrows(ServiceException.class, () -> attachmentService.download(attach2));
            assertEquals(ErrorCodeConstants.FUND_VOUCHER_NOT_EXISTS.getCode(), ex.getCode());
            as(FIN);
            assertNotNull(attachmentService.download(attach1));
            ex = assertThrows(ServiceException.class, () -> attachmentService.download(attach2));
            assertEquals(ErrorCodeConstants.FUND_VOUCHER_NOT_EXISTS.getCode(), ex.getCode());

            // ---------- tenant 2：同一登录 id 只能看到 tenant 2，且不能跨租户写/锁 ----------
            asTenant(PAYER, 2L);
            PageResult<Map<String, Object>> myRet2 = returnService.myPage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, myRet2.getTotal());
            assertEquals(return2, num(myRet2.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> returnService.get(return1));
            assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), ex.getCode());
            PageResult<Map<String, Object>> myAdv2 = statsService.myPage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, myAdv2.getTotal());
            assertEquals(payment2, num(myAdv2.getList().get(0).get("paymentId")));
            assertEquals(Collections.singletonList(String.valueOf(payment2)),
                    csvColumn(statsService.myExport(new LinkedHashMap<>()), "paymentId"));

            asTenant(FIN, 2L);
            PageResult<Map<String, Object>> retPage2 = returnService.page(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, retPage2.getTotal());
            assertEquals(return2, num(retPage2.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> returnService.get(return1));
            assertEquals(ErrorCodeConstants.FUND_RECEIVABLE_RETURN_NOT_EXISTS.getCode(), ex.getCode());
            PageResult<Map<String, Object>> repPage2 = repaymentService.page(null, null, null, null, null, null, 1, 100);
            assertEquals(1L, repPage2.getTotal());
            assertEquals(repay2, num(repPage2.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> repaymentService.get(repay1));
            assertEquals(ErrorCodeConstants.FUND_REPAYMENT_NOT_EXISTS.getCode(), ex.getCode());
            PageResult<Map<String, Object>> purPage2 = purchaseService.page(null, null, null, 1, 100);
            assertEquals(1L, purPage2.getTotal());
            assertEquals(purchase2, num(purPage2.getList().get(0).get("id")));
            ex = assertThrows(ServiceException.class, () -> purchaseService.get(purchase1));
            assertEquals(ErrorCodeConstants.FUND_PURCHASE_NOT_EXISTS.getCode(), ex.getCode());
            ex = assertThrows(ServiceException.class, () -> purchaseService.cancel(key(), body("purchaseId", purchase1, "reason", "跨租户取消")));
            assertEquals(ErrorCodeConstants.FUND_PURCHASE_NOT_EXISTS.getCode(), ex.getCode());
            assertNotNull(purchaseService.designationList(app2).get("current"));
            assertNull(purchaseService.designationList(app1).get("current"));
            PageResult<Map<String, Object>> advPage2 = statsService.advancePage(new LinkedHashMap<>(), 1, 100);
            assertEquals(1L, advPage2.getTotal());
            assertEquals(payment2, num(advPage2.getList().get(0).get("paymentId")));
            ex = assertThrows(ServiceException.class, () -> statsService.advanceGet(payment1));
            assertEquals(ErrorCodeConstants.FUND_PAYMENT_NOT_EXISTS.getCode(), ex.getCode());
            assertEquals(Collections.singletonList(String.valueOf(payment2)),
                    csvColumn(statsService.advanceExport(new LinkedHashMap<>()), "paymentId"));
            asTenant(DOWNLOADER, 2L);
            assertNotNull(attachmentService.download(attach2));
            ex = assertThrows(ServiceException.class, () -> attachmentService.download(attach1));
            assertEquals(ErrorCodeConstants.FUND_VOUCHER_NOT_EXISTS.getCode(), ex.getCode());

            // ---------- 落库 tenant_id：13 张资金表/明细/附件/幂等均按当前租户写入 ----------
            for (String t : Arrays.asList(
                    "foray_procurement_purchase", "foray_procurement_payment", "foray_procurement_fund_ledger",
                    "foray_procurement_repayment", "foray_procurement_repayment_item",
                    "foray_procurement_refund", "foray_procurement_refund_item", "foray_procurement_reconciliation",
                    "foray_procurement_receivable_return", "foray_procurement_receivable_return_item",
                    "foray_procurement_fund_voucher", "foray_procurement_fund_idempotency",
                    "foray_procurement_purchaser_designation")) {
                assertEquals(0, count(t + " WHERE tenant_id IS NULL OR tenant_id NOT IN (1,2)"), t + " tenant_id 非法");
                assertTrue(count(t + " WHERE tenant_id = 1") > 0, t + " 缺少租户1行");
                assertTrue(count(t + " WHERE tenant_id = 2") > 0, t + " 缺少租户2行");
            }

            // ---------- 正常登录 tenantId=null 回落单组织租户1；非法租户 0/负 必须拒绝 ----------
            asTenant(PAYER, null);
            PageResult<Map<String, Object>> fallback = returnService.myPage(new LinkedHashMap<>(), 1, 10);
            assertEquals(1L, fallback.getTotal());
            assertEquals(return1, num(fallback.getList().get(0).get("id")));
            asTenant(FIN, null);
            assertEquals(1L, statsService.advancePage(new LinkedHashMap<>(), 1, 10).getTotal());
            asTenant(PAYER, 0L);
            assertThrows(AccessDeniedException.class, () -> returnService.myPage(new LinkedHashMap<>(), 1, 10));
            asTenant(PAYER, -1L);
            assertThrows(AccessDeniedException.class, () -> returnService.myPage(new LinkedHashMap<>(), 1, 10));
        } finally {
            CURRENT_TENANT = oldTenant;
            SecurityContextHolder.clearContext();
        }
    }

    /** 按列名解析导出 CSV 的数据列（仅用于 paymentId 等无逗号列）。 */
    private static List<String> csvColumn(String csv, String column) {
        String[] lines = csv.replace("\uFEFF", "").split("\n");
        int idx = Arrays.asList(lines[0].split(",", -1)).indexOf(column);
        assertTrue(idx >= 0, "CSV 缺少列 " + column + ": " + lines[0]);
        List<String> out = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.startsWith("TOTAL")) continue;
            out.add(line.split(",", -1)[idx]);
        }
        return out;
    }

    @Configuration
    @EnableTransactionManagement
    @MapperScan(basePackages = "cn.iocoder.yudao.module.foray.procurement.dal.mysql",
            sqlSessionFactoryRef = "sqlSessionFactory")
    @ComponentScan("cn.iocoder.yudao.module.foray.procurement.service.fund")
    static class TestConfig {

        /** 真实财务（25701）角色成员；默认仅 FIN，G9 用例可临时加入/回收以验证重放前拒绝。 */
        private static final Set<Long> FINANCE_ROLE_USERS = new HashSet<>(Collections.singletonList(FIN));

        @Bean
        public DataSource dataSource() {
            return pool;
        }

        @Bean
        public MybatisSqlSessionFactoryBean sqlSessionFactory(DataSource dataSource) {
            MybatisSqlSessionFactoryBean fb = new MybatisSqlSessionFactoryBean();
            fb.setDataSource(dataSource);
            MybatisConfiguration cfg = new MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            fb.setConfiguration(cfg);
            fb.setGlobalConfig(new GlobalConfig().setBanner(false)
                    .setMetaObjectHandler(new DefaultDBFieldHandler()));
            MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
            fb.setPlugins(interceptor);
            return fb;
        }

        @Bean
        public DataSourceTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        /** 按用户授予权限：FIN 拥有全部 22 项；普通成员不具备财务查询权限（AUD-09/14 越权不在 mock 层被掩盖）。 */
        private static Set<String> permsFor(Long userId) {
            if (Objects.equals(userId, FIN)) {
                return new HashSet<>(Arrays.asList(PERMISSIONS));
            }
            if (Objects.equals(userId, PAYER)) {
                return new HashSet<>(Arrays.asList(
                        FundConstants.PERM_PAYMENT_REGISTER, FundConstants.PERM_REPAYMENT_CREATE,
                        FundConstants.PERM_PURCHASE_CANCEL, FundConstants.PERM_RECEIVABLE_RETURN_CREATE));
            }
            if (Objects.equals(userId, HANDLER)) {
                return new HashSet<>(Arrays.asList(
                        FundConstants.PERM_REPAYMENT_CREATE, FundConstants.PERM_PAYMENT_REGISTER));
            }
            if (Objects.equals(userId, PAYER2)) {
                return new HashSet<>(Arrays.asList(
                        FundConstants.PERM_PAYMENT_REGISTER, FundConstants.PERM_PURCHASE_CANCEL,
                        FundConstants.PERM_RECEIVABLE_RETURN_CREATE));
            }
            if (Objects.equals(userId, HANDLER2)) {
                return new HashSet<>(Collections.singletonList(FundConstants.PERM_REPAYMENT_CREATE));
            }
            if (Objects.equals(userId, QUERY)) {
                return new HashSet<>(Arrays.asList(
                        FundConstants.PERM_RECEIVABLE_RETURN_QUERY, FundConstants.PERM_PAYMENT_REGISTER,
                        FundConstants.PERM_RECEIVABLE_RETURN_CREATE));
            }
            if (Objects.equals(userId, DOWNLOADER)) {
                return new HashSet<>(Collections.singletonList(FundConstants.PERM_ATTACHMENT_DOWNLOAD));
            }
            if (Objects.equals(userId, MENU_VOID)) {
                // 仅菜单权限（作废 + 查询），没有真实财务角色 25701
                return new HashSet<>(Arrays.asList(
                        FundConstants.PERM_RECEIVABLE_RETURN_VOID, FundConstants.PERM_RECEIVABLE_RETURN_QUERY));
            }
            return Collections.emptySet();
        }

        @Bean
        public PermissionApi permissionApi() {
            return mock(PermissionApi.class, inv -> {
                String m = inv.getMethod().getName();
                if ("hasAnyPermissions".equals(m)) {
                    Long userId = (Long) inv.getArguments()[0];
                    Set<String> perms = permsFor(userId);
                    List<String> requested = flattenStrings(inv.getArguments(), 1);
                    boolean any = false;
                    for (String p : requested) {
                        if (perms.contains(p)) {
                            any = true;
                            break;
                        }
                    }
                    return CommonResult.success(any);
                }
                if ("hasAnyRoles".equals(m)) {
                    List<String> requested = flattenStrings(inv.getArguments(), 1);
                    return CommonResult.success(requested.contains(FundConstants.ROLE_CODE_FINANCE)
                            && FINANCE_ROLE_USERS.contains(inv.getArguments()[0]));
                }
                return null;
            });
        }

        @Bean
        public AdminUserApi adminUserApi() {
            return mock(AdminUserApi.class, inv -> {
                if ("getUser".equals(inv.getMethod().getName())) {
                    Long id = (Long) inv.getArguments()[0];
                    String nickname = nicknameOf(id);
                    if (nickname != null) {
                        AdminUserRespDTO u = new AdminUserRespDTO();
                        u.setId(id);
                        u.setNickname(nickname);
                        u.setStatus(0);
                        u.setDeptId(100L);
                        return CommonResult.success(u);
                    }
                    return CommonResult.success(null);
                }
                return null;
            });
        }

        private static String nicknameOf(Long id) {
            if (Objects.equals(id, FIN)) return "财务";
            if (Objects.equals(id, PAYER)) return "付款人";
            if (Objects.equals(id, PAYER2)) return "付款人二";
            if (Objects.equals(id, HANDLER)) return "经办";
            if (Objects.equals(id, HANDLER2)) return "经办二";
            if (Objects.equals(id, QUERY)) return "查询员";
            if (Objects.equals(id, DOWNLOADER)) return "下载员";
            if (Objects.equals(id, MENU_VOID)) return "作废菜单员";
            if (Objects.equals(id, OTHER)) return "路人";
            return null;
        }

        @Bean
        public DeptApi deptApi() {
            return mock(DeptApi.class, inv -> {
                if ("getDept".equals(inv.getMethod().getName())) {
                    DeptRespDTO d = new DeptRespDTO();
                    d.setId(100L);
                    d.setName("IT测试部");
                    return CommonResult.success(d);
                }
                return null;
            });
        }

        @Bean
        public NotifyMessageSendApi notifyMessageSendApi() {
            return mock(NotifyMessageSendApi.class);
        }

        @Bean
        public FileApi fileApi() {
            return mock(FileApi.class, inv -> {
                if ("getRegisteredFileContent".equals(inv.getMethod().getName())) {
                    return CommonResult.success(new byte[]{1});
                }
                return null;
            });
        }

        private static List<String> flattenStrings(Object[] args, int from) {
            List<String> out = new ArrayList<>();
            for (int i = from; i < args.length; i++) {
                Object a = args[i];
                if (a instanceof String[]) {
                    out.addAll(Arrays.asList((String[]) a));
                } else if (a instanceof String) {
                    out.add((String) a);
                }
            }
            return out;
        }
    }
}
