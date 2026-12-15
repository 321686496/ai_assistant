package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.InterviewRound;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 统计查询的真实 JPA 校验（Task 14 stats 端点依赖）：
 * status 是 @Enumerated 字段，按状态计数必须传枚举——传 String 在 Hibernate 6 会抛类型不匹配，
 * 该用例锁死这一契约；同时验证各统计口径均排除软删数据。
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:career_stats;MODE=PostgreSQL;INIT=CREATE SCHEMA IF NOT EXISTS career;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.default_schema=career",
        "spring.flyway.enabled=false"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(CareerQueryRepositoryTest.TestConfig.class)
class CareerQueryRepositoryTest {

    @Autowired ApplicationRepository applications;
    @Autowired InterviewRoundRepository rounds;
    @Autowired TestEntityManager em;

    @Test
    void 按状态统计只计未删除申请() {
        applications.saveAndFlush(application("a-1", ApplicationStatus.WISHLIST, false));
        applications.saveAndFlush(application("a-2", ApplicationStatus.WISHLIST, false));
        applications.saveAndFlush(application("a-3", ApplicationStatus.INTERVIEWING, false));
        applications.saveAndFlush(application("a-4", ApplicationStatus.WISHLIST, true));

        assertThat(applications.countByStatusAndDeletedFalse(ApplicationStatus.WISHLIST)).isEqualTo(2);
        assertThat(applications.countByStatusAndDeletedFalse(ApplicationStatus.INTERVIEWING)).isEqualTo(1);
        assertThat(applications.countByStatusAndDeletedFalse(ApplicationStatus.OFFER)).isZero();
        assertThat(applications.countByDeletedFalse()).isEqualTo(3);
    }

    @Test
    void 轮次总数排除软删() {
        rounds.saveAndFlush(round("rd-1", "a-1", false));
        rounds.saveAndFlush(round("rd-2", "a-1", true));
        em.flush();

        assertThat(rounds.countByDeletedFalse()).isEqualTo(1);
    }

    private Application application(String id, ApplicationStatus status, boolean deleted) {
        Application application = Application.create(id, "u-1", "c-1", "p-1", "r-1", "30k", "");
        application.changeStatus(status);
        if (deleted) {
            application.softDelete();
        }
        return application;
    }

    private InterviewRound round(String id, String applicationId, boolean deleted) {
        InterviewRound round = InterviewRound.create(id, applicationId, "TECH1",
                Instant.parse("2026-12-05T02:00:00Z"), "线上", "");
        if (deleted) {
            round.softDelete();
        }
        return round;
    }

    /** 只加载 JPA 相关自动配置，避免主应用启动类的 Feign/Nacos 注解进入本切片。 */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = Application.class)
    @EnableJpaRepositories(basePackageClasses = ApplicationRepository.class)
    static class TestConfig {
    }
}
