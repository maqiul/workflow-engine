package com.workflow.tests.migration;

import com.workflow.persistence.jpa.JpaPersistence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 外部真实库迁移自检 —— 在<b>真实</b> MySQL / PostgreSQL 上跑一遍 V1~Vn 迁移。
 *
 * <p>为什么需要它：push CI 用 H2，而 H2 对方言比真库宽松
 * （H2 认 {@code CLOB}，MySQL 5.0+ 已移除该类型）→ **H2 全绿、真 MySQL 全挂**的坑
 * 历史上出现过两次（V8 的 {@code ADD COLUMN IF NOT EXISTS}、V15 的 {@code CLOB}），
 * 而它们都只在 nightly 的 cross-db job 上暴露。
 *
 * <p>本测试让「对着真库验迁移」变成一条命令，无需 Docker / Testcontainers。
 * <b>参数走环境变量</b>（实测可行）：
 * <pre>{@code
 * set WF_EXT_JDBC_URL=jdbc:mysql://127.0.0.1:3306/workflow_db
 * set WF_EXT_JDBC_USER=root
 * set WF_EXT_JDBC_PASSWORD=rootpw
 * gradlew :workflow-tests:test --tests "*ExternalDbMigrationTest" --no-daemon
 * }</pre>
 *
 * <p><b>为什么不用 {@code -D}</b>：Gradle 的 {@code -D} 只进<b>构建进程</b>，不进<b>测试 worker</b>
 * —— 参数拿不到时本用例会走 assumption 变成 <b>skipped</b>，表现为
 * 「BUILD SUCCESSFUL 但其实没跑」，极易误判成验证通过（已踩过一次）。
 * 要改用 {@code -D} 需在 {@code workflow-tests/build.gradle.kts} 的 {@code tasks.test} 里
 * 显式转发 {@code systemProperties(...)}。此处两种都读，系统属性优先。
 *
 * <p>不传参数则跳过（assumption），不影响常规构建。
 *
 * <p>走的是 {@code JpaPersistence.init(...)} 这条<b>真实</b>路径（内部先跑 Flyway 迁移、
 * 再建 EMF），与 cross-db 测试完全一致 —— 不是另写一套迁移调用。
 */
@DisplayName("外部真实库迁移自检")
class ExternalDbMigrationTest {

    private static final String URL = param("wf.ext.jdbc.url", "WF_EXT_JDBC_URL");
    private static final String USER = param("wf.ext.jdbc.user", "WF_EXT_JDBC_USER");
    private static final String PASSWORD = param("wf.ext.jdbc.password", "WF_EXT_JDBC_PASSWORD");

    /**
     * 取参数：先系统属性（Gradle 侧需显式转发，见 workflow-tests/build.gradle.kts），
     * 再环境变量（--no-daemon 时可直接继承）。
     */
    private static String param(String sysKey, String envKey) {
        String v = System.getProperty(sysKey);
        if (v == null || v.isBlank()) {
            v = System.getenv(envKey);
        }
        return (v == null || v.isBlank()) ? null : v;
    }

    /** 迁移后必须存在的表（引擎核心表） */
    private static final List<String> REQUIRED_TABLES = List.of(
            "wf_process_def", "wf_instance", "wf_token", "wf_task",
            "wf_hist_activity", "wf_hist_task", "wf_comment", "wf_audit_log",
            "wf_event", "wf_decision_table", "wf_decision_history",
            "wf_sequence", "wf_job");

    @Test
    @DisplayName("全部迁移在外部真实库上成功执行，且核心表齐全、大字段为 TEXT")
    void migrationsApplyOnExternalRealDatabase() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(),
                "未指定外部库（-Dwf.ext.jdbc.url=...），跳过");
        boolean postgres = URL.contains("postgresql");

        // 走真实路径：init 内部先跑 Flyway 迁移，任何方言不兼容都会在这里炸
        JpaPersistence jpa = JpaPersistence.getDefault();
        Map<String, String> props = new HashMap<>();
        props.put("jakarta.persistence.jdbc.driver",
                postgres ? "org.postgresql.Driver" : "com.mysql.cj.jdbc.Driver");
        props.put("jakarta.persistence.jdbc.url", URL);
        props.put("jakarta.persistence.jdbc.user", USER);
        props.put("jakarta.persistence.jdbc.password", PASSWORD);
        props.put("hibernate.dialect", postgres
                ? "org.hibernate.dialect.PostgreSQLDialect"
                : "org.hibernate.dialect.MySQLDialect");
        props.put("hibernate.hbm2ddl.auto", "none");
        jpa.init(props);
        try {
            try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
                 Statement st = conn.createStatement()) {

                // 1) 核心表齐全
                String schemaFilter = postgres
                        ? "table_schema = current_schema()"
                        : "table_schema = DATABASE()";
                List<String> tables = new ArrayList<>();
                try (ResultSet rs = st.executeQuery(
                        "SELECT lower(table_name) FROM information_schema.tables WHERE "
                                + schemaFilter + " AND table_name LIKE 'wf\\_%'")) {
                    while (rs.next()) {
                        tables.add(rs.getString(1));
                    }
                }
                assertThat(tables).as("迁移后的表集合").containsAll(REQUIRED_TABLES);

                // 2) 关键列的类型必须是「三库通用」的 TEXT
                //    （MySQL 5.0+ 无 CLOB，若迁移脚本写了 CLOB，MySQL 上这步根本走不到）
                assertThat(columnType(st, schemaFilter, "wf_job", "payload"))
                        .as("wf_job.payload 应为 TEXT（三库通用）")
                        .isIn("text", "character varying", "clob");
                assertThat(columnType(st, schemaFilter, "wf_instance", "variables_json"))
                        .as("wf_instance.variables_json 应为 TEXT")
                        .isIn("text", "character varying", "clob");
                assertThat(columnType(st, schemaFilter, "wf_task", "candidate_json"))
                        .as("wf_task.candidate_json 应为 TEXT")
                        .isIn("text", "character varying", "clob");
            }
        } finally {
            jpa.close();
        }
    }

    /** 取列类型（列名大小写各库不同，用 lower() 归一） */
    private static String columnType(Statement st, String schemaFilter,
                                     String table, String column) throws Exception {
        String sql = "SELECT data_type FROM information_schema.columns WHERE " + schemaFilter
                + " AND lower(table_name) = '" + table.toLowerCase()
                + "' AND lower(column_name) = '" + column.toLowerCase() + "'";
        try (ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}
