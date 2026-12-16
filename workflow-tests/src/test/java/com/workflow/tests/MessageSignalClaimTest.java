package com.workflow.tests;

import com.workflow.builder.ProcessBuilder;
import com.workflow.definition.Candidate;
import com.workflow.definition.ProcessDefinition;
import com.workflow.engine.WorkflowEngine;
import com.workflow.engine.WorkflowEngineBuilder;
import com.workflow.enums.InstanceStatus;
import com.workflow.persistence.jpa.JpaPersistence;
import com.workflow.persistence.mybatis.MybatisPersistence;
import com.workflow.repository.EventRepository;
import com.workflow.repository.InMemoryEventRepository;
import com.workflow.runtime.TaskInstance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 消息/信号触发的「原子认领」语义 —— v3.27.0 把定时器扫描改成先认领后动作，
 * 本类把同一判据延伸到 {@code triggerMessageEvent / triggerSignalEvent}：
 * DB 实现逐行以 DELETE 影响行数认领，返回值只含本次真正删掉的行，
 * 并发双触发（两个节点各发一次同键消息 / 同信号）时同一行只会被报给一方。
 *
 * <p>InMemory 版本就先删先得（Map.remove 输者拿 null），三套仓储语义至此对齐；
 * 教训同 TimerClaimTest：这条竞态在内存版验证等于没验证，必须由真库扛。
 */
@DisplayName("消息/信号触发原子认领（多节点双发安全）")
class MessageSignalClaimTest {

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

    /** 顺序语义：首触发认领全部匹配行、二次落空、无行落空 —— 三套仓储同一断言。 */
    @Test
    @DisplayName("trigger 返回值即认领结果，二次触发落空（三套仓储一致）")
    void claimResultAcrossRepositories() {
        for (String which : List.of("InMemory", "JPA", "MyBatis")) {
            EventRepository repo = freshRepo(which);
            String iid = "ms-claim-" + which;
            String sigA = iid + "-a";
            String sigB = iid + "-b";

            assertThat(repo.triggerMessageEvent("m", "none"))
                    .as(which + ": 无匹配行时触发应返回空").isEmpty();

            repo.saveMessageEvent(iid, "waitMsg", "m", "k1");
            assertThat(repo.triggerMessageEvent("m", "k1"))
                    .as(which + ": 首次触发应认领到实例").containsExactly(iid);
            assertThat(repo.triggerMessageEvent("m", "k1"))
                    .as(which + ": 同一行二次触发应落空").isEmpty();

            // 信号广播：多行一次性认领，二次全落空
            repo.saveSignalEvent(sigA, "waitSig", "s");
            repo.saveSignalEvent(sigB, "waitSig", "s");
            assertThat(repo.triggerSignalEvent("s"))
                    .as(which + ": 信号广播应认领全部等待实例")
                    .containsExactlyInAnyOrder(sigA, sigB);
            assertThat(repo.triggerSignalEvent("s"))
                    .as(which + ": 已认领的信号行不应再次返回").isEmpty();
        }
    }

    /**
     * 真库并发竞态：N 线程同时触发同一消息/同一信号，每行的认领总数恰为 1。
     * 旧「SELECT+逐行删但忽略影响行数」实现在这里会把同一行报给多方。
     */
    @Test
    @DisplayName("并发触发每行恰被认领一次（JPA / MyBatis 真库）")
    void concurrentTriggerClaimsEachRowOnce() throws Exception {
        for (String which : List.of("JPA", "MyBatis")) {
            EventRepository repo = freshRepo(which);
            String msgIid = "ms-race-" + which;
            String sigA = msgIid + "-a";
            String sigB = msgIid + "-b";
            repo.saveMessageEvent(msgIid, "waitMsg", "m", "race");
            repo.saveSignalEvent(sigA, "waitSig", "broadcast");
            repo.saveSignalEvent(sigB, "waitSig", "broadcast");

            int racers = 8;
            List<String> claimed = race(racers, () -> {
                List<String> got = new ArrayList<>(repo.triggerMessageEvent("m", "race"));
                got.addAll(repo.triggerSignalEvent("broadcast"));
                return got;
            });

            assertThat(claimed).as(which + ": 每行恰被认领一次，共 3 行")
                    .containsExactlyInAnyOrder(msgIid, sigA, sigB);
            assertThat(repo.triggerMessageEvent("m", "race"))
                    .as(which + ": 并发结束后消息行应已消费").isEmpty();
            assertThat(repo.triggerSignalEvent("broadcast"))
                    .as(which + ": 并发结束后信号行应已消费").isEmpty();
        }
    }

    /** 引擎级回归：推进后同键二次发送认领落空，实例只推进一次、不报错。 */
    @Test
    @DisplayName("JPA 引擎双发 sendMessage 只推进一次")
    void doubleSendAdvancesOnce() {
        freshRepo("JPA");
        jpa.inTransaction(em -> {
            em.createNativeQuery("DELETE FROM wf_task").executeUpdate();
            em.createNativeQuery("DELETE FROM wf_instance").executeUpdate();
            em.createNativeQuery("DELETE FROM wf_process_def").executeUpdate();
            return null;
        });
        WorkflowEngine engine = WorkflowEngineBuilder
                .builder(jpa.processRepo(), jpa.instanceRepo(), jpa.taskRepo())
                .eventRepository(jpa.eventRepo())
                .build();

        ProcessDefinition def = ProcessBuilder.create("msg-double-send")
                .start("start")
                .messageEvent("waitApproval", "等待审批", "approvalMessage", "${orderId}")
                .userTask("review", "复核", Candidate.ofAny("alice"))
                .end("end")
                .connect("start", "waitApproval")
                .connect("waitApproval", "review")
                .connect("review", "end")
                .build();
        jpa.processRepo().save(def);

        String instanceId = engine.start("msg-double-send", Map.of("orderId", "42"));

        engine.sendMessage("approvalMessage", "42");
        engine.sendMessage("approvalMessage", "42");

        assertThat(engine.getInstance(instanceId).getStatus())
                .as("消息应恰好把实例推进到 review").isEqualTo(InstanceStatus.RUNNING);
        List<TaskInstance> reviews = engine.getInstance(instanceId).getTasks().stream()
                .filter(t -> "review".equals(t.getNodeId()))
                .toList();
        assertThat(reviews).as("二次发送认领落空，review 任务应唯一").hasSize(1);
        engine.shutdown();
    }

    private static List<String> race(int racers, java.util.function.Supplier<List<String>> action)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<String> claimed = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(racers);
        try {
            List<Future<List<String>>> futures = new ArrayList<>();
            for (int i = 0; i < racers; i++) {
                futures.add(pool.submit(() -> {
                    awaitStart(start);
                    return action.get();
                }));
            }
            start.countDown();
            for (Future<List<String>> f : futures) {
                claimed.addAll(f.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        return claimed;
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
