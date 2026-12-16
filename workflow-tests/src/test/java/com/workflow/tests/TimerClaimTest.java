package com.workflow.tests;

import com.workflow.builder.ProcessBuilder;
import com.workflow.definition.Candidate;
import com.workflow.definition.ProcessDefinition;
import com.workflow.engine.WorkflowEngine;
import com.workflow.engine.WorkflowEngineBuilder;
import com.workflow.enums.TaskStatus;
import com.workflow.persistence.jpa.JpaPersistence;
import com.workflow.persistence.mybatis.MybatisPersistence;
import com.workflow.repository.EventRepository;
import com.workflow.repository.InMemoryEventRepository;
import com.workflow.repository.InMemoryInstanceRepository;
import com.workflow.repository.InMemoryProcessRepository;
import com.workflow.repository.InMemoryTaskRepository;
import com.workflow.runtime.TaskInstance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 定时器消费的「原子认领」语义 —— 多节点同时扫描 {@code checkAndTriggerTimers}
 * 时，同一个定时器行只能有一个节点触发成功。
 *
 * <p>根锁只在单 JVM 内串行，跨节点防重复触发全靠
 * {@link EventRepository#cancelTimer} 返回值 = 真实删掉的行。
 * 教训同源于一众跨仓储探针：这条语义只在内存版验证等于没验证 ——
 * 真库上的「先查后删」竞态（find+remove 拿不到冲突）必须由 DB 实现扛住并发。
 */
@DisplayName("定时器原子认领（多节点触发安全）")
class TimerClaimTest {

    private static JpaPersistence jpa;
    private static MybatisPersistence mb;

    @BeforeAll
    static void startDatabases() {
        jpa = JpaPersistence.getDefault();
        jpa.init();
        mb = MybatisPersistence.getDefault();
        mb.init();
    }

    private EventRepository freshRepo(String which) {
        switch (which) {
            case "JPA" -> {
                jpa.inTransaction(em -> em.createNativeQuery("DELETE FROM wf_event").executeUpdate());
                return jpa.eventRepo();
            }
            case "MyBatis" -> {
                mb.clearTables();
                return mb.eventRepo();
            }
            default -> {
                return new InMemoryEventRepository();
            }
        }
    }

    /** 顺序语义：首次消费赢、二次落空、无行也落空 —— 三套仓储同一断言。 */
    @Test
    @DisplayName("cancelTimer 返回值即认领结果（三套仓储一致）")
    void claimResultAcrossRepositories() {
        for (String which : List.of("InMemory", "JPA", "MyBatis")) {
            EventRepository repo = freshRepo(which);
            String iid = "timer-claim-" + which;

            assertThat(repo.cancelTimer(iid, "missing"))
                    .as(which + ": 无行时认领必须失败").isFalse();

            repo.saveTimerEvent(iid, "t1", Instant.now().minusSeconds(1), false);

            assertThat(repo.cancelTimer(iid, "t1"))
                    .as(which + ": 首次消费应赢").isTrue();
            assertThat(repo.cancelTimer(iid, "t1"))
                    .as(which + ": 同一行二次消费应落空").isFalse();
            assertThat(repo.getExpiredTimers(Instant.now()))
                    .as(which + ": 消费后不应再被扫描到").isEmpty();
        }
    }

    /**
     * 真库并发竞态：N 线程同时对同一行发起认领，恰好一个赢。
     * 这是「两个节点同时跑 checkAndTriggerTimers」的仓储级还原 ——
     * find+remove 式实现在这里会给出多个 true，条件 DELETE 只会给一个。
     */
    @Test
    @DisplayName("并发认领恰好一个赢家（JPA / MyBatis 真库）")
    void concurrentClaimHasSingleWinner() throws Exception {
        for (String which : List.of("JPA", "MyBatis")) {
            EventRepository repo = freshRepo(which);
            String iid = "timer-race-" + which;
            repo.saveTimerEvent(iid, "t1", Instant.now().minusSeconds(1), false);

            int racers = 8;
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger winners = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(racers);
            try {
                List<Future<?>> futures = new java.util.ArrayList<>();
                for (int i = 0; i < racers; i++) {
                    futures.add(pool.submit(() -> {
                        awaitStart(start);
                        if (repo.cancelTimer(iid, "t1")) {
                            winners.incrementAndGet();
                        }
                    }));
                }
                start.countDown();
                for (Future<?> f : futures) {
                    f.get(30, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(winners.get())
                    .as(which + ": 并发认领只能有一个赢家").isEqualTo(1);
        }
    }

    /** 引擎级回归：非中断定时器双扫描只推进一次（第二次认领落空静默跳过）。 */
    @Test
    @DisplayName("非中断定时器：连续两轮扫描不产生第二个升级任务")
    void secondScanDoesNotAdvanceAgain() throws Exception {
        InMemoryEventRepository eventRepo = new InMemoryEventRepository();
        InMemoryProcessRepository procRepo = new InMemoryProcessRepository();
        WorkflowEngine engine = WorkflowEngineBuilder
                .builder(procRepo, new InMemoryInstanceRepository(),
                        new InMemoryTaskRepository())
                .eventRepository(eventRepo)
                .conflictRetries(0)
                .build();

        ProcessDefinition def = ProcessBuilder.create("timer-double-scan")
                .start("start")
                .userTask("review", "审核", Candidate.ofAny("alice"))
                .timerBoundary("timeout", "超时", "review", 100, false)
                .userTask("escalate", "升级处理", Candidate.ofAny("bob"))
                .end("end")
                .connect("start", "review")
                .connect("review", "timeout")
                .connect("timeout", "escalate")
                .connect("escalate", "end")
                .build();
        procRepo.save(def);

        // 非中断定时器挂在 review 任务创建时（TokenAdvancer 边界循环），无需先完成审核
        String instanceId = engine.start("timer-double-scan", Map.of());
        assertThat(engine.getInstance(instanceId).getTasks())
                .as("review 待办应已建立并附带定时器").hasSize(1);
        Thread.sleep(200);

        engine.checkAndTriggerTimers();
        engine.checkAndTriggerTimers();

        List<TaskInstance> escalates = engine.getInstance(instanceId).getTasks().stream()
                .filter(t -> "escalate".equals(t.getNodeId()) && t.getStatus() == TaskStatus.PENDING)
                .toList();
        assertThat(escalates).as("双扫描至多触发一次").hasSize(1);
        engine.shutdown();
    }

    private static void awaitStart(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ie);
        }
    }
}
