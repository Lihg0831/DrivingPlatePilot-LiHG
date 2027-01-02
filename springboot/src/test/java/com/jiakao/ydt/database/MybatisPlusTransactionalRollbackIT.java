package com.jiakao.ydt.database;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-05 §8 #12 / AC-05-10 real MySQL 8 verification for
 * {@code Spring Boot 3.5.16 + mybatis-plus-spring-boot3-starter 3.5.6 + mybatis-spring 3.0.3}:
 * <ul>
 *   <li>Boots {@link YdtApplication} against an isolated temporary MySQL 8 schema with Flyway 11.x;</li>
 *   <li>Verifies {@code MybatisPlusConfig} ({@link PaginationInnerInterceptor}) and {@code @MapperScan};</li>
 *   <li>Verifies {@code @Transactional} rollback and commit via real Spring AOP proxy & MyBatis-Plus mapper.</li>
 * </ul>
 */
@EnabledIfEnvironmentVariable(named = "RUN_MYSQL_FLYWAY_TESTS", matches = "true")
@SpringBootTest(
        classes = {YdtApplication.class, MybatisPlusTransactionalRollbackIT.TxProbeConfig.class},
        properties = {
                "spring.cache.type=simple",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key",
                "app.questions.builtin-seed-enabled=false",
                "app.external-reminder.enabled=false"
        }
)
class MybatisPlusTransactionalRollbackIT {

    private static final String HOST = System.getenv().getOrDefault("TEST_MYSQL_HOST", "127.0.0.1");
    private static final String PORT = System.getenv().getOrDefault("TEST_MYSQL_PORT", "3306");
    private static final String USER = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "root");
    private static final String PASSWORD = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "");
    private static final String TEMP_DB = "jiakao_mp_tx_verify";

    @Autowired
    private MybatisPlusInterceptor mybatisPlusInterceptor;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private TxProbeService txProbeService;

    private static String jdbcUrl(String db) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + db
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";
    }

    @DynamicPropertySource
    static void createIsolatedSchemaAndRegisterDatasource(DynamicPropertyRegistry registry) throws Exception {
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + TEMP_DB + "`");
            st.execute("CREATE DATABASE `" + TEMP_DB + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        registry.add("spring.datasource.url", () -> jdbcUrl(TEMP_DB));
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @AfterAll
    static void dropIsolatedSchema() throws Exception {
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + TEMP_DB + "`");
        }
    }

    @Test
    void mybatisPlusConfigAndPaginationInterceptorOperateOnRealMysql8() {
        assertThat(mybatisPlusInterceptor.getInterceptors())
                .hasSize(1)
                .first()
                .isInstanceOfSatisfying(PaginationInnerInterceptor.class,
                        p -> assertThat(p.getDbType()).isEqualTo(DbType.MYSQL));

        Page<SysUser> page = sysUserMapper.selectPage(new Page<>(1, 5), null);
        assertThat(page).isNotNull();
        assertThat(page.getTotal()).isGreaterThanOrEqualTo(0L);
    }

    @Test
    void transactionalMethodRollsBackOnExceptionAndCommitsOnSuccess() {
        String rollbackUsername = "tx_rb_" + UUID.randomUUID().toString().substring(0, 8);
        assertThatThrownBy(() -> txProbeService.insertThenThrow(rollbackUsername))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("forced rollback");

        Long afterRollback = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, rollbackUsername));
        assertThat(afterRollback)
                .as("@Transactional 抛异常后 MyBatis-Plus 插入行必须彻底回滚")
                .isZero();

        String commitUsername = "tx_ok_" + UUID.randomUUID().toString().substring(0, 8);
        txProbeService.insertAndCommit(commitUsername);

        Long afterCommit = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, commitUsername));
        assertThat(afterCommit)
                .as("@Transactional 正常返回后 MyBatis-Plus 插入行必须成功提交")
                .isEqualTo(1L);
    }

    @TestConfiguration
    static class TxProbeConfig {
        @Bean
        TxProbeService txProbeService(SysUserMapper sysUserMapper) {
            return new TxProbeService(sysUserMapper);
        }
    }

    static class TxProbeService {
        private final SysUserMapper sysUserMapper;

        TxProbeService(SysUserMapper sysUserMapper) {
            this.sysUserMapper = sysUserMapper;
        }

        @Transactional(rollbackFor = Exception.class)
        public void insertThenThrow(String username) {
            sysUserMapper.insert(newUser(username));
            Long insideTx = sysUserMapper.selectCount(
                    new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
            assertThat(insideTx).isEqualTo(1L);
            throw new IllegalStateException("forced rollback");
        }

        @Transactional(rollbackFor = Exception.class)
        public void insertAndCommit(String username) {
            sysUserMapper.insert(newUser(username));
        }

        private static SysUser newUser(String username) {
            SysUser user = new SysUser();
            user.setUsername(username);
            user.setPassword("$2a$10$probeplaceholderhashvalue000000000000000000000000000000");
            user.setRoleCode("STUDENT");
            user.setStatus(1);
            user.setTokenVersion(0);
            return user;
        }
    }
}
