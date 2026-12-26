package cn.iocoder.yudao.module.foray.procurement.service.fund;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F7 安全守卫（不依赖 MySQL）：
 * 1) 未显式配置凭证/库名时 resolver 返回 null，不再回落仓库内共享凭证（creds/f6.cnf）或共享库；
 * 2) 共享/开发/系统库名被拒绝，专用库名通过。
 */
class FundItGuardTest {

    @Test
    void resolveCnf_hasNoRepoLocalFallback() {
        String saved = System.getProperty("foray.fund.it.cnf");
        try {
            System.clearProperty("foray.fund.it.cnf");
            String env = System.getenv("FORAY_FUND_IT_CNF");
            if (env == null || env.isBlank()) {
                assertNull(FundMysqlConcurrencyTest.resolveCnf(),
                        "未显式配置时不得回落仓库内共享凭证");
                File explicit = new File("/tmp/fund-it-explicit.cnf");
                System.setProperty("foray.fund.it.cnf", explicit.getAbsolutePath());
                assertEquals(explicit, FundMysqlConcurrencyTest.resolveCnf(),
                        "显式 JVM 属性应被采用");
            } else {
                assertEquals(new File(env.trim()), FundMysqlConcurrencyTest.resolveCnf(),
                        "显式环境变量应被采用");
            }
        } finally {
            if (saved == null) System.clearProperty("foray.fund.it.cnf");
            else System.setProperty("foray.fund.it.cnf", saved);
        }
    }

    @Test
    void resolveDb_hasNoFallback() {
        String saved = System.getProperty("foray.fund.it.db");
        try {
            System.clearProperty("foray.fund.it.db");
            String env = System.getenv("FORAY_FUND_IT_DB");
            if (env == null || env.isBlank()) {
                assertNull(FundMysqlConcurrencyTest.resolveDb(),
                        "未显式配置时不得回落共享库");
                System.setProperty("foray.fund.it.db", "f6_t28");
                assertEquals("f6_t28", FundMysqlConcurrencyTest.resolveDb(),
                        "显式 JVM 属性应被采用");
            } else {
                assertEquals(env.trim(), FundMysqlConcurrencyTest.resolveDb(),
                        "显式环境变量应被采用");
            }
        } finally {
            if (saved == null) System.clearProperty("foray.fund.it.db");
            else System.setProperty("foray.fund.it.db", saved);
        }
    }

    @Test
    void sharedAndUnsafeDbNamesAreRejected() {
        String[] bad = {"f6_phase3", "f6_review", "f6", "foray_oa", "mysql", "information_schema", "sys",
                "foray_dev", "prod_foray", "", "f6;drop"};
        for (String b : bad) {
            assertThrows(IllegalStateException.class,
                    () -> FundMysqlConcurrencyTest.validateDedicatedDbName(b), "应拒绝库名: " + b);
        }
        FundMysqlConcurrencyTest.validateDedicatedDbName("f6_t28");
        FundMysqlConcurrencyTest.validateDedicatedDbName("f6_it_20261222");
        FundMysqlConcurrencyTest.validateDedicatedDbName("fund_test_1");
    }

    /**
     * F13：DDL 前必须确认目标专用库为空。任何预存表（含同名 17 张资金表）都应拒绝，
     * 空库才放行；拒绝发生在建表前，因此不会清理/覆盖预存对象。
     */
    @Test
    void nonEmptyTargetSchemaIsRejected_beforeAnyDdl() {
        // 空库允许
        FundMysqlConcurrencyTest.ensureEmptyTargetSchema("f6_t30", Collections.emptyList());
        // 同名 17 张资金表预存（上一轮遗留或误连）同样必须拒绝
        List<String> sameName = Arrays.asList(FundMysqlConcurrencyTest.TABLES.toArray(new String[0]));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> FundMysqlConcurrencyTest.ensureEmptyTargetSchema("f6_t30", sameName));
        assertTrue(e.getMessage().contains("非空"), "拒绝信息应说明目标库非空");
        // 任意哨兵表也必须拒绝
        assertThrows(IllegalStateException.class,
                () -> FundMysqlConcurrencyTest.ensureEmptyTargetSchema("f6_t30",
                        Collections.singletonList("sentinel_pre_existing")));
    }
}
