# CHANGELOG

自研工作流引擎（workflow-engine）变更日志。格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

项目状态：**v3.28.0**
- v3.15.0 — 进生产底盘加固（① 超时调度重启恢复 ✅ / ② REST 鉴权 ✅ / ③ 集群乐观锁 ✅ / ④ 批量迁移 ✅）
- v3.16.0 — Flowable BPMN 导入兼容性加固（修硬失败 / 消除会签静默降级 / 未知属性不再静默丢弃）
- v3.17.0 — 候选组组织架构支持（模型层 `groupIds` / 展开失败即抛出 / 导出往返对称 / 管理员改派通道）
- v3.18.0 — 发布最后一公里（版本号唯一来源 / 真实可解析的发布坐标 / 异常基类 / nightly 真库验证）
- v3.19.0 — 嵌入式集成（接入宿主 DataSource 与事务 / 独立 Flyway 历史表 / 连接池不再传递给消费方）
- v3.20.0 — 审批意见一等能力（Comment + 三套持久化 + REST 端点 + Flyway V10；不随历史保留策略清理）
- v3.21.0 — 运行期变量写入（setVariable / setVariables + 保留前缀拒写 + 审计含新旧值 + REST 端点）
- v3.22.0 — 任务查询条件下推（TaskFilter + 三套仓储下推 + 粗筛精筛分离 + 清掉孤儿方法）
- v3.23.0 — 按候选组查待办（findPendingByGroup）+ 依赖与 CI 守卫（Dependabot / dependency-review）
- v3.24.0 — 依赖安全补丁与 CI 守卫修复（6 项依赖升级含 3 个 CVE 修复 / actions 升 node24 运行时 / Dependabot ignore 策略）
- v3.25.0 — 接入缺口补齐（监听口进接口 + 修 remove 静默失效 / onCancelled 事件 / claim·setAssignee 一等公民 / deleteInstance）
- v3.25.1 — businessKey 启动幂等（补 v3.25.0 的语义尾巴）+ WfAuditLogEntity 显式登记（消除隐式扫描隐患）
- v3.25.2 — 历史/意见 seq 改用数据库序列（技术债 J13，跨重启/节点单调）
- v3.26.0 — 持久化异步作业执行器（`wf_job` 原子领取/租约/退避重试/死信；超时调度换实现零改引擎）
- v3.26.1 — 依赖拆雷（mybatis-plus 不再抬消费方版本，G-17）+ 作业生命周期绑定实例终态
- v3.26.2 — V15 `CLOB`→`TEXT`（MySQL 无 CLOB，炸跨库）+ 迁移脚本三库方言守卫
- v3.27.0 — 边界定时器多节点安全（原子认领触发）+ J15 收编 + 测试探针共用
- v3.27.1 — 消息/信号触发同款原子认领（`triggerMessageEvent`/`triggerSignalEvent` 返回值只含本次真正删掉的行，多节点双发不再重复上报）

---

## [3.28.0] - 2026-12-16

### 修复
- **异步作业执行器的完成写加「所有权围栏」**（v3.26.0 租约模型的遗留缺口）：`claim` 是原子的，
  但收尾三写（成功删除 / `markRetry` / `markFailed`）原来只按 `WHERE id=?` —— worker 执行超过
  租约、作业被其他节点接管后，它的迟到写照样落在别人的行上：**成功路径会把新持有者正在跑的行删掉**
  （作业凭空消失，违反 at-least-once），**失败路径会把别人的在途行清锁重排**（放大重复执行 +
  污染重试计数）。现统一为 `WHERE id=? AND lock_owner=?` 围栏：
  - 归属只比 **owner 是否仍是自己**，不比租约是否过期 —— 租约到期但无人接管时，原 worker 的
    收尾依然合法生效（慢不是罪）；一旦被接管（claim 覆写 owner），迟到写全部落空
  - `JobExecutor` 成功路径改用 `deleteIfOwnedBy`，`markRetry`/`markFailed` 传本节点 id；
    围栏失守时打 warn 并如实返回 false，不误计数
  - `delete(jobId)` 保留无条件语义（取消 / 按实例清理本就不问归属）
  - 复用现有 `lock_owner` 列，**无迁移、无新列**
- **破坏性变更**（`JobRepository` SPI）：`markRetry(jobId, error, nextDueAt)` →
  `markRetry(jobId, owner, error, nextDueAt)`、`markFailed(jobId, error)` →
  `markFailed(jobId, owner, error)`，返回值 `void` → `boolean`（围栏是否命中）；新增
  `boolean deleteIfOwnedBy(jobId, owner)`。第三方实现须同步改谓词；`JobExecutor` 内部调用已更新。
  围栏刻意做成**强制而非可选** —— 可选的围栏等于没有围栏。

### 测试
- `JobRepositoryConsistencyTest` 新增「三套：被接管后原持有者的迟到写全部落空」（InMemory/JPA/MyBatis
  同断言：接管后 node-A 的删除/重试/死信写均 false，node-B 的行状态/归属/计数原封不动），
  既有顺序用例织入围栏判定（非持有者写落空、锁释放后需重新领取才能写死信）
- **变异校验**：摘掉 JPA `deleteIfOwnedBy` 的 owner 谓词 → 两条围栏用例精准红、
  领取互斥/租约接管等不碰围栏的用例不连坐；还原后 `--rerun-tasks` 全量重跑绿

---

## [3.27.1] - 2026-12-16

### 修复
- **消息/信号事件的触发改为原子认领**（v3.27.0 定时器修复的延伸，同一竞态家族）：
  `triggerMessageEvent` / `triggerSignalEvent` 的 JPA/MyBatis 实现原为「SELECT 拿列表 →
  逐行删除但**忽略影响行数**」——两个节点并发发同键消息/同信号时，双方的 SELECT 都能看到
  同一行，于是同一实例被**重复上报给两方**（推进阶段虽有实例乐观锁兜底，但事件消费语义已破，
  与 InMemory 版「remove 即认领、输者拿空」也不对等）。现统一为：
  - DB 实现逐行以条件 DELETE（复合主键 `instanceId + nodeId`）**影响行数 = 1** 作为认领判据，
    返回值只含本次调用真正删掉的行
  - 接口签名不变（**无破坏性变更**），javadoc 明确「返回列表 = 本次认领的行」契约；
    InMemory 本就先删先得，无需改动，三套仓储语义至此对齐
  - `sendMessage`/`sendSignal` 引擎侧逻辑不变——拿到谁认领的列表推进谁即可
  - 新测试 `MessageSignalClaimTest`：三套仓储顺序认领一致（首触发认领全部匹配行/二次落空）+
    JPA/MyBatis 真库 8 线程并发触发**每行恰被认领一次** + JPA 引擎双发 `sendMessage` 只推进一次回归；
    **变异校验**：MyBatis 侧退回「忽略影响行数」→ 并发用例精准报红（重复上报实证），其余不连坐

---

## [3.27.0] - 2026-12-16

### 修复
- **边界定时器跨节点重复触发**（Phase 7 分布式调度缺口）：`checkAndTriggerTimers()` 原实现是
  「读到到期行 → 各自推进 → 触发后才删行」——根锁只在单 JVM 内串行，两个节点同轮扫描会
  **各自通过全部前置校验**，非中断定时器被双推进（多出一个升级分支任务），乐观锁罩不住
  （后提交方读到的也是新 revision，CAS 恒成立）。现改为**先原子消费定时器行、抢到者才推进**：
  - `EventRepository.cancelTimer` 返回 `void` → **`boolean`**（影响行数 = 认领判据）
  - 引擎侧把消费挪到所有状态变更**之前**、仍在同一事务内 —— 推进失败回滚则定时器行复活，
    下一轮扫描重试；与 `wf_job` 作业执行器的原子领取（v3.26.0）同一套语义，扫描可由任意节点发起
  - 三套仓储：InMemory（remove 命中与否）、JPA（`find+remove` 改条件 bulk DELETE 取真实行数——
    `remove` 延迟执行拿不到冲突信息）、MyBatis（`deleteByKey` 影响行数）
  - 前置校验（实例非 RUNNING / 节点失配 / 无等待 Token）保持在认领**之前**——
    挂起实例的定时器不被消费，恢复后仍可触发（与旧行为一致）
  - 新测试 `TimerClaimTest`：三套仓储认领语义一致（首赢/二次落空/无行落空）+
    JPA/MyBatis 真库 8 线程并发认领**恰好一个赢家** + 非中断双扫描不重复推进回归；
    **变异校验**：MyBatis 侧退回 find+remove → 并发用例精确报红（其余不连坐）

### 破坏性变更
- `EventRepository.cancelTimer` 返回类型 `void` → `boolean`。第三方实现须返回「本次调用是否
  真正删掉了该行」；返回 `false` 的调用方（引擎已内置此约定）不得推进。忽略返回值的既有
  调用代码无需改动，编译不受影响。

### 内部清理（行为不变）
- **J15 收编**：`JpaTaskRepository` / `JpaInstanceRepository` / `JpaAuditLogRepository` 三份逐字
  相同的私有 `runInOrOpenTx` 合并为 `JpaPersistence.runInOrOpenTx`（保留 `bindCurrentEm`
  绑定与 `TransactionContext` 共享两套机制的原语义）；顺带订正 `JpaHistoryRepository`
  类注释里「恒为 null、死代码」的过期说法
- **G4/D-R**：`JpaTransactionAtomicityTest` 两处内联匿名 exploding 仓储改用共享
  `tests.support.ExplodingAuditLogRepository`，与 MyBatis 原子性用例同一探针

### 测试
- 全量 `gradlew build --rerun-tasks` 实测（新基线）：**595+ 用例 / 0 failed / 0 errors**
  （本轮新增 `TimerClaimTest` 3 用例；上一基线 546/35 是 v3.23.0 口径，v3.25~v3.26 新增用例后未重跑）

---

## [3.26.2] - 2026-10-22

### 修复
- **V15 迁移用了 MySQL 不支持的 `CLOB` 类型** —— `wf_job.payload CLOB` 在真 MySQL 8.4 上直接语法错误，导致**两个 MySQL 跨库测试全挂、PG 全过**（PG 支持 CLOB，症状与当初 V8 的 `ADD COLUMN IF NOT EXISTS` 一模一样，只在 nightly 抓得到）。
  改为 `TEXT`（与 V1 的约定一致：TEXT 三库通用）。**这是同类问题的第二次**（V8 / V15），故一并加了自动化守卫。
  - 注：V15 从未在任何库上成功应用过（MySQL 直接失败、PG 侧为临时容器），直接改内容不影响 checksum 校验。

### 新增
- **迁移脚本三库方言守卫**（`MigrationDialectGuardTest`）：扫描 `db/migration/*.sql` 的**非注释行**，禁止出现单库专属语法
  —— `ADD COLUMN IF NOT EXISTS`（MariaDB 扩展）、`COMMENT ON COLUMN`（PG 专属）、`CLOB`（MySQL 5.0+ 已移除）、
  `CREATE INDEX IF NOT EXISTS`、`SERIAL`（PG 专有）。报错带**文件名 + 行号 + 原因 + 正确写法**。
  已做**变异校验**（故意放回 `CLOB` → 守卫确实报红 → 还原转绿），确保它不是"从不会响的假保险"。

---

## [3.26.1] - 2026-10-22

### 修复 / 补全
- **G-17：MyBatis-Plus 不再向消费方传递版本**。此前 `api("com.baomidou:mybatis-plus:3.5.17")` 会把版本顶给消费方 —— 消费方若自带其它版本（如 Spring Boot 生态的 3.5.7），Gradle 的冲突解决默认「选最高版本」，会被强制抬到 3.5.17，可能触发 `NoSuchMethodError`。
  - **取证**：`MybatisPersistence` 的公开签名只暴露 `org.apache.ibatis.*`（`SqlSession`/`SqlSessionFactory`），**零 `com.baomidou.*`**；原先"必须用 api"的说法混淆了「暴露的类型」与「内部 ORM」。
  - **改法**：`api("org.mybatis:mybatis:3.5.19")`（真正暴露的类型）+ `compileOnly("com.baomidou:mybatis-plus:3.5.17")`（内部 ORM，与本模块 HikariCP / H2 的处理一致）。测试侧显式补 `testRuntimeOnly`。
  - **验证**：生成的 POM 里 `mybatis-plus` **完全消失**，`mybatis` = compile scope。
  - **版本安全**：`FieldStrategy.ALWAYS`（引擎唯一用到的较新 API）自 3.5.7 起即存在（javap 实测校验）。
  - ⚠️ 消费方使用 MyBatis 持久化模块时**需自行引入 mybatis-plus**（用 MyBatis 实现却没装 MyBatis-Plus 本身就是缺依赖）。
- **作业与实例生命周期绑定**：实例进终态（完成 / 终止 / 撤回）时清掉该实例遗留的作业，避免「实例已结束、作业还在库里等着触发」的孤儿作业。引擎新增可选 `jobRepository`（`WorkflowEngineBuilder.jobRepository(...)`），未注入时行为不变。

---

## [3.26.0] - 2026-10-22

定位：**补齐持久化异步作业执行器** —— 这是与 Flowable 等成熟引擎相比最实在的一块缺口
（Flowable 有 async executor：作业持久化 + 重试 + 死信 + 跨重启；本项目此前只有内存定时器）。
本次**不新建第二套机制**：作业执行器是底座，超时只是其中一种作业类型。

### 新增
- **`Job` 作业领域对象 + `JobRepository`（InMemory / JPA / MyBatis 三套）**：
  作业落库（`wf_job` 表，Flyway **V15**，多方言安全）→ 进程重启后作业仍在，
  不必再靠「扫描任务 + 按 createTime 重算到期时刻」这种派生式恢复。
  仓储接口是**抽象**方法而非 default —— 缺实现必须编译期暴露（内存绿、真库炸的老坑）。
- **`JobExecutor`**：轮询 + **原子领取**（带条件 UPDATE，影响行数 > 0 才算领到）+ **租约**
  （节点崩溃后作业可被别人接管，不丢）+ **退避重试**（base × 2^n，封顶）
  + **死信**（重试耗尽转 `FAILED`，行保留可查，不静默丢失）+ 优雅停机 + 死信观测。
- **`PersistentJobTimeoutScheduler`**：实现既有 `TimeoutScheduler` 接口 → **引擎 30+ 调用点零改动**，
  换实现只是换一行注入。作业 id = taskId，任务完成/驳回/转办时取消超时 = 按 id 删作业，天然幂等。

### 解决的问题
- **内存调度器回调抛异常 = 超时永久丢失**（只打一行 error log，此后该任务永不超时、审批静默卡死）→ 现在会重试，最终进死信可查。
- **多节点各自扫描恢复 → 重复触发**（原先靠"回调前重查任务状态"幂等兜底，浪费且有竞态）→ 现在靠原子领取，作业只被一个节点执行。
- **无任何可见性**（"哪些作业待处理/失败了"答不上来）→ `JobExecutor.deadLetters()` + `JobRepository.countByState`。

### 验证
`JobExecutorTest`(8：执行后删除/未到期不执行/退避重试/重试耗尽进死信/多节点并发领取只成功一次/租约过期可接管/重启后仍在/无处理器直接死信)
+ `JobRepositoryConsistencyTest`(3，三套一致，含**真库并发领取互斥**与租约接管)
+ `PersistentTimeoutJobTest`(2：超时报作业/完成后取消作业)。全量 `gradle build` 绿。

---

## [3.25.2] - 2026-09-16

### 变更
- **历史/意见 seq 改用数据库序列**（技术债 J13）：此前 `HistoricActivityInstance` / `HistoricTaskInstance` / `Comment` 各持一个进程内 `AtomicLong`，重启归零、集群下同实例跨节点推进 + 同毫秒会撞号导致定序错乱（domain 注释早标注"多实例部署须改用数据库序列"）。新增 `wf_sequence` 序列表（Flyway **V14**，跨库通用，不依赖各库原生 `SEQUENCE` 语法）；JPA/MyBatis 仓储 save 时**新行取号、update 保留**（活动 close 不重设 seq，避免定序键漂移），取号与业务写入同事务。InMemory 保持进程内（单机无碍）。`HistoryConsistencyTest.seqSourcedFromDbSequence` 断言 seq 落在序列区间且无重复。

---

## [3.25.1] - 2026-09-16

### 补全 / 修复
- **businessKey 启动幂等**（G-01 补全）：v3.25.0 加了 `business_key` 列与 `findByBusinessKey`，但 `start` 没做重复校验 —— 同单号重复提交仍会建重复实例。现补：`start(key, businessKey, ...)` 若同 `businessKey` 已有 **RUNNING** 实例则抛 `IllegalStateException` 拒绝；办结/终止后允许同单号重新发起（仅 RUNNING 算冲突）。`BusinessKeyIdempotencyTest` 覆盖四态 + 并发。查重与落库用 **businessKey 级锁**（`bk:` 前缀，锁顺序 bk→instance 单向、无反向嵌套 → 不死锁）串行化，消除并发同单号双提交竞态（进程内有效；多节点仍需分布式锁，属集群话题）。
- **WfAuditLogEntity 显式登记**（技术债 J15）：此前不在 `persistence.xml` 的 `<class>` 列表、靠 Hibernate 自动扫描才生效，走的路径与其它显式登记实体不同，扫描行为一旦变化会静默丢审计。补进登记列表。

---

## [3.25.0] - 2026-09-16

定位：**核实《接入缺口清单》后，补齐引擎侧"独立、明确、无争议"的缺口**。源自对 OA 侧 377 个 Flowable 调用点普查清单的逐条代码核实 —— 清单准确度很高，但订正掉伪缺口（G-11 identityLink 其实可读）与需产品决策项（G-12 自由任务、G-04 变量检索路线）后，先做能干净落地的。数据模型大改（businessKey / initiator 列、实例查询下推）留待替换 PoC，不在本次。

### 新增
- **任务办理人 `assignee` 一等公民**（G-06）：`claim(taskId, userId)`（候选人认领，校验在候选池内）、`setAssignee(taskId, userId)`（直接指派，可非候选人）—— **taskId 不变**，认领/指派后由 assignee 独占办理、办完即完成；`assignee == null` 完全走原候选池逻辑（向后兼容）。区别于 `transferTask` 的"关闭原任务 + 新建单人任务"简化模拟。Flyway **V11** 给 `wf_task` 加 `assignee` 列，三套仓储读写映射（含 update 分支）均有往返测试。
- **`TaskListener.onCancelled(task, reason)`**（G-05）：实例终止 / 改道跳转（`jumpToNode`、`jumpTokenToNode`）/ 减签 四类"待办被销毁但非办结"路径统一派发，`reason` 取 `terminated`/`jumped`/`sign-removed`；接入方据此清理待办投影，消除"任务消失但待办仍显示可办"的脏行。撤回仍走既有 `onWithdrawn`。
- **`TaskListener.onAssigned(task, assignee)`**：认领 / 指派事件。
- **`HistoryRepository.deleteInstance(instanceId)`**（G-14）：按实例精确删活动 + 历史任务（管理员清理误提交实例），三套实现 + 跨三套一致性测试；**不删审批意见**（意见是审批证据，独立于历史保留策略）。
- **实例读出口 `findByIds` / `findByStartedAfter`**（G-03-R，v2 清单新增）：对账的真相源查询 —— 按 id 集合批量取实例、按创建时间增量扫描。抽象方法强制三套实现，`InstanceReadQueryTest` 跨三套一致。
- **`businessKey` / `initiator` 一等公民列**（G-01 / G-02）：`start(key, businessKey, initiator, vars)` 新重载；`wf_instance` 加两列 + 索引（Flyway **V12**，多方言安全、无 `IF NOT EXISTS`），三套读写映射；`findByBusinessKey` / `findByBusinessKeyContains` / `findByInitiator` 三套查询出口。`initiator` 与 `__initiator` 变量双写、向后兼容。
- **多实例节点改道回归**（G-08）：`MultiInstanceJumpTest` 钉死会签节点"整体进/出"改道语义 —— 回退时 MI 全部待办终止（不留脏待办）、跳入时按集合重新展开每人一任务。引擎 MI 是单 token 展开模型，`jumpToNode`/`jumpTokenToNode` 覆盖"整个会签一起改道"；Flowable 的"只移部分 MI execution"是模型差异，属 facade 层（`removeSign` + jump 组合），非引擎 API 职责。

### 修复
- **监听器注销静默失效**（G-07）：`removeExecutionListener/removeTaskListener` 此前对 `getExecutionListeners()` 返回的**副本**调 `remove`，注销完全无效（监听器一直挂着 → 长跑内存泄漏 + 重复触发）。改为 `ListenerSupport` 操作内部列表。
- **监听注册口提升进 `IWorkflowEngine`**（G-07）：`add/removeExecutionListener`、`add/removeTaskListener` 从只在具体类 `WorkflowEngine` 提到接口，接入方无需 `((WorkflowEngine) engine)` 强转即可面向接口注册。

### 验证
全量 `gradle build` 绿。新增 `ClaimAssignTest`(InMemory 5) + `Jpa/MybatisClaimAssignTest`(各 2，覆盖 insert/update 分支持久化往返) + `HistoryConsistencyTest.deleteInstanceAcrossRepositories`(三套) + `Phase1ListenerQueryTest` remove 回归(2)。`assignee` 默认 null 保证零回归。

---

## [3.24.0] - 2026-09-12

定位：**把依赖安全与 CI 守卫的账结掉**。引擎代码零改动，无 API 变更、无行为变更。

> 起点是 Dependabot 一次性提了 7 个 PR，**7 个全红**。红本身不稀奇，稀奇的是连
> 「setup-java 4→6」这种纯版本号替换也红 —— 那说明红的原因跟代码无关。查下去确认是
> 两层叠加：① `dependency-review` 报「Dependency review is not supported on this
> repository」，即仓库级 Dependency graph 没开；② 所有 job 都在报 Node.js 20 弃用警告。
> **假红比真红更贵**：它会训练人无视红灯，真出问题时没人再看。

### 变更

- **依赖升级 6 项**（均经 `gradle build --rerun-tasks` 全量验证，546 用例口径不变）：

  | 依赖 | 原 → 新 | 动机 |
  |---|---|---|
  | fastjson2 | 2.0.49 → 2.0.65 | AutoType 授权绕过修复（官方标注 security fix release） |
  | logback-classic | 1.5.6 → 1.6.3 | `MDCBasedDiscriminator` 路径穿越（CVE-2026-19880） |
  | assertj-core | 3.25.3 → 3.27.7 | `isXmlEqualTo` XXE（CVE-2026-24400） |
  | postgresql | 42.7.4 → 42.7.13 | SCRAM channel-binding 降级改为 fail-closed |
  | slf4j-api | 2.0.13 → 2.0.19 | patch 跟进 |
  | h2 | 2.2.224 → 2.5.250 | 测试/演示用（生产为 MySQL/PG），由 CI 覆盖 |

- **CI 守卫修复**：
  - 显式声明 `permissions: contents: read` —— 不声明会继承仓库默认策略，让需要额外
    权限的 action 以「Resource not accessible by integration」一类看不出所以然的错误失败；
  - 4 个 action 全部升到 node24 运行时，消掉弃用警告：`checkout` v4→v7、
    `setup-java` v4→v6、`gradle/actions/setup-gradle` v3→v6、
    `dependency-review-action` v4→v5；
  - 去掉 `comment-summary-in-pr`：该选项要求 `pull-requests: write`，而 Dependabot
    触发的 run 拿到的 `GITHUB_TOKEN` 恒为只读（GitHub 的硬性安全降级，声明也不生效），
    评论必然 403 —— 那会让每一只依赖升级 PR 都飘红。比对结果本就写进 job summary，够看；
  - 注释里写明 Dependency graph 是仓库级前置条件，并说明它改文件改不动。
- **Dependabot ignore 策略 4 条**（hibernate-core major / `org.flywaydb:*` major /
  mysql-connector-j major / jakarta.persistence-api minor+major）：每条都写明
  「为什么现在不升」与「什么时候该放开」，免得半年后被当成无从判断的历史包袱。
- **删除死变量 `logbackVersion`**：定义了但全仓零引用（Dependabot 也没动它 ——
  它无从判断这个变量是否被使用）。logback 版本实际写在各子模块的字面量里。

### 未做（有意）

- **hibernate-core 6.4.4 → 7.4.7.Final**：CI 试跑直接构建失败，需专门一轮适配与回归。
- **flyway-core 12.8.1 → 13.5.0**：CI 试跑构建失败，且触碰存量库 checksum 敏感区。
- **mysql-connector-j 8.4.0 → 26.7.0**：这只 PR 的 build 是绿的 —— 但绿灯并不覆盖驱动
  真正被用到的路径（cross-db 真库套件在 PR 上是跳过状态），先跑通 cross-db 再升。
- **jakarta.persistence-api 3.1.0 → 3.2.0**：规范 API 必须与实现端配对（Hibernate 6.4.4
  属 Jakarta EE 10 / JPA 3.1）。单独跳 3.2 会造出「规范 3.2 + 实现 6.4」这种编译能过、
  单测能过、但不在任何人兼容矩阵里的组合。

### 需人工完成

- ⚠️ **仓库开启 Dependency graph**（Settings → Advanced Security）：否则
  `dependency-review` 恒红，且这是仓库级开关，改文件改不动。

---

## [3.23.0] - 2026-09-12

定位：**补齐「按候选组查待办」的仓储具名方法**，并把依赖守卫补上。

> 这一版的起点是一次**核查**，不是一个需求。原以为要新做按组查询，查下去发现整条链路
> （`TaskQuery.candidateGroup` → `TaskFilter.candidateGroup` → `matches` 查 `groupIds`
> → 三套仓储 `findPaged` 下推）**早就通了**，缺的只是仓储契约上一个对称的具名方法。
> 把「已经能做的」和「还没做的」分清，比闷头加功能重要 —— 否则很容易把已有能力和新代码
> 叠成两套语义。

### 新增

- **`TaskRepository.findPendingByGroup(String groupId)`**：按候选组查待办任务。
  与 `findPendingByUser` 的分工是**快照语义**的两面 —— 那个查「组展开后的具体人」，
  这个查「任务当初来自哪个组」：
  - 组里后来新加了人，旧任务不该突然冒到新人面前（这正是快照的正当性），
    但组管理员仍需要看到「我们组名下还挂着哪些待办」；
  - **调用方没注入 `GroupResolver` 时组保持未展开**，这类任务 `userIds` 为空、
    对任何人都不可办理 —— `findPendingByUser` 对它完全失明，只有按组查能看到它们，
    进而用 `adminTransferTask` 兜底；
  - 刻意用 `default` 而非抽象方法：三套官方仓储的 `findPaged` 都已下推，
    default 天然继承下推能力，不必再让每个实现复制一遍同样的两行

### CI / 依赖治理

- **`.github/dependabot.yml`**：gradle 生态（weekly，minor + patch 合成一个 PR）
  + github-actions 生态（monthly）。合成小版本是刻意的 —— 一次扫描冒十几个几乎不改代码的
  PR，review 疲劳之下真正该看的那个 major 升级反而被淹没
- **`ci.yml` 新增 `dependency-review` job**（仅 PR，`fail-on-severity: high`）：
  比对 base/head 的依赖差异，拦住「PR 新增的依赖自带已知漏洞」。
  这是唯一能提前拦的时机 —— merge 之后再发现，补丁得走一轮完整发版
- 存量依赖的漏洞告警是**仓库级开关**（Settings → Code security → Dependabot alerts），
  无法用文件配置，需人工开启一次

### 测试

- `TaskFilterPushdownTest` 新增 2 个用例（该类共 7 个），三套仓储跑同一份断言：
  - 按组查能看到个人查询天然失明的**未展开任务**（`userIds` 为空的那种）
  - 查询构建器与仓储的按组两条路语义一致 —— 防的是「同一件事两套过滤逻辑各自演化」

---

## [3.22.0] - 2026-09-12

定位：**把查询条件下推到数据库**，并清掉一个零调用的孤儿方法。

> ⚠️ **修的是一个「功能对、量级错」的缺口**：`TaskQuery` 与 `findPendingByUser`
> 都是「把整张 `wf_task` 拉进内存，再用 stream 过滤」。功能测试全绿 ——
> 因为内存里过滤十行和过滤一万行看起来一模一样 —— 直到任务表到了真实量级，
> 「查我的待办」这条最高频的查询要读全库。

### 新增

- **`TaskFilter`**：可下推条件的载体，同时是三套仓储共用的**语义裁判**
  （`matches` 精筛 / `finish` 排序分页 / `candidateLikePattern` 粗筛模式）
- **`TaskRepository.findPaged(TaskFilter)` / `countByFilter(TaskFilter)`**：
  契约是「过滤 + 排序 + 分页都已完成」；默认实现退化为全量 + 内存，三套官方仓储覆写为下推版
- **`IWorkflowEngine.findTasks(TaskFilter)` / `countTasks(TaskFilter)`**：
  刻意用 `default` 而非抽象方法 —— 它提供的是**性能路径**，不是缺失能力，
  默认实现的结果与下推版逐条一致

### 设计要点

- **两类条件，两种命运**：实例 id / 状态 / 节点 / 候选人在 `wf_task` 表里有列，SQL 能直接过滤；
  流程 key、定义版本、流程变量长在 `wf_instance` 上，任务表没冗余这三列，
  只能回到内存里按实例补齐
- **候选人只能粗筛**：候选人躺在 JSON 列里，没有结构化索引，SQL 侧只能
  `candidate_json LIKE '%"u1"%'`。JSON 字符串值自带引号，所以 `u1` 不会误配 `u10`；
  但候选组名与用户 id 同名时仍会中假阳性 —— 交给 `matches` 精筛兜掉，
  **粗筛只影响性能，不影响正确性**
- **`limit` 只在 SQL 过滤精确时才下推**：一旦走了粗筛，若还让 SQL 先截断，
  假阳性会把真匹配挤出这一页，调用方看到的是「明明有数据却不足一页」。
  所以粗筛场景的分页挪到精筛之后
- **`count` 绕过分页**：分页组件靠它算总页数，带上 `limit` 会让总页数随每页大小漂移

### 修复

- 删掉 `JpaHistoryRepository` / `MybatisHistoryRepository` 上**零调用的
  `deleteByInstanceId`**（`public` 但非 `@Override`，注释自称「测试隔离用」，而测试从未用过它）。
  它压根**没法被调用**：调用方手里是 `HistoryRepository` 类型，看不见实现类的额外方法 ——
  真要支持「按实例删历史」，那该是接口能力，不是实现细节
- `AbstractCrossDbTest.requireDocker()` 连**探测异常**一起兜：Testcontainers 的
  `DockerMachineClient` 解析 PATH 时不认条目尾部的空格（GitHub Desktop 会写进
  `C:\...\GitHubDesktop\bin `），于是 `isDockerAvailable()` 直接抛 `InvalidPathException`，
  「本机跑不了跨库用例」被记账成 FAILED 而非 SKIPPED，让本地构建假红

### 测试

新增 `TaskFilterPushdownTest`（三套仓储跑同一份断言，5 个用例），专盯下推之后最容易
出错的三处：候选人 LIKE 的边界（`u1` vs `u10`）、粗筛的假阳性（组名与用户名同名）、
粗筛场景下的分页位置。

全量 **544 用例（509 通过 / 0 失败 / 0 错误 / 35 跳过）**，基线 539 净增 5 逐项吻合。

---

## [3.21.0] - 2026-09-12

定位：**把「流程变量」从只读上下文变成可写状态**。

> ⚠️ **修的是一个「看着能改、其实没改」的缺口**：`ProcessInstance.setVariable` 一直是 public，
> 但仓储是拷贝语义 —— `engine.getInstance(id)` 拿到的是副本，改它等于没改；
> `getVariables()` 又返回不可变视图，连「直接改 map」这条歪路也堵着。
> 于是运行期想改一个金额、补一个字段，只能绕开引擎直接写仓储：
> 拿**锁、事务、审计**三者去换一次写操作。

### 新增

- **引擎 API**：`setVariable(instanceId, key, value, operator)` /
  `setVariables(instanceId, Map, operator)` —— 一次锁、一次事务、一条审计，要么全成、要么全不动
- **`AuditEventType.VARIABLE_UPDATED`**：审计 detail 记下**新旧值**（审计要能回答「改前是什么」）
- **`VariableValidator.validateOne`**：运行期只校类型、**不校必填**
- **REST 端点**：`POST /api/instances/{id}/variables`
- **`ProcessInstance.removeVariable`**：`value = null` 即清除该变量

### 设计要点

- **`__` 前缀是安全边界，不是命名风格**：引擎内部变量一律拒写 ——
  `__initiator` 决定「谁能撤回」、`__mi_<tokenId>` / `__dynamic_<tokenId>` 决定节点幂等、
  `__sub_<tokenId>` 决定子流程不重发。放进来就是漏洞：伪造 `__initiator` 可越权撤回他人流程，
  把 `__mi_*` 写成 `expanded` 能让会签节点**根本不展开任务**。
- **运行期不复查必填**：改一个 key 时，定义里其它必填项早已存在于实例中；
  拿整体 schema 再校一遍只会把「只想改金额」变成「必须把全部变量再传一次」。
  未声明的变量**放行** —— 运行时变量本就允许临时出现（循环标记、动态办理人来源都不在 schema 里）。
- **允许 RUNNING + SUSPENDED**：挂起暂停的是「推进」而非「数据」，挂起 → 改数据 → 恢复是常规运维动作；
  已结束实例一律拒绝 —— 事后改数据会污染审计与效能报表。
  （对比：`migrateInstance` 只允许 RUNNING，因为它改的是流程结构。）
- **`null` = 真删 key，而非存 null 占位**：JSON 序列化会丢掉 null 值，
  「存 null」在 InMemory（key 还在、值为 null）与 JPA/MyBatis（key 没了）下会分叉成两种结果。
- **批量之所以必要**：多个变量共同决定一个网关分支时，逐个调用会在中间态留下「只改了一半」的
  瞬时快照，此刻若有并发推进读到它，分支就走错了。

### 测试

- 新增 35 用例：`SetVariableTest`(14，InMemory) / `JpaSetVariableTest`(7) /
  `MybatisSetVariableTest`(7) / `RestVariableApiTest`(7)
- 关键用例「改完的变量真的参与路由」：改闸门变量后，下一次推进走的是另一条分支
- JPA 版额外直查原生列 `wf_instance.variables_json`，绕过 ORM 缓存证明写的是库
- 本轮 `--rerun-tasks` 实测：**PASSED 504 / FAILED 0 / ERRORS 0 / SKIPPED 35**（总 539）。
  基线 469 + 新增 35 逐项吻合，可复核（跨库 35 项需 Docker）

---

## [3.20.0] - 2026-09-12

定位：**把审批意见从审计日志的附属字段提升为一等数据**。

> ⚠️ **修的是一个归档级的缺口**：驳回理由、审批附言此前只落在 `wf_audit_log.detail`，
> 而审计日志是**会被历史保留策略清理**的。于是最需要长期留存的「谁说了什么」，
> 恰恰是第一批被删掉的数据 —— 等要做归档导出时，意见已经不在了。

### 新增

- **`com.workflow.runtime.Comment`** + **`com.workflow.enums.CommentType`**（8 种类型，
  区分「纯评论」与「随审批动作产生」两类语义）
- **`CommentRepository`**（全抽象、无 default 方法 —— 遵循 `HistoryRepository` 的教训）
  + **`InMemoryCommentRepository`**
- **引擎 API**：`addComment` / `getTaskComments` / `getInstanceComments` / `supportsComments`，
  以及 `completeTask(taskId, userId, approved, comment)` 四参重载（意见与审批动作同事务）
- **`rejectTask` 的 reason 同步落一条 `REJECT` 意见**（此前只进 AuditLog）
- **三套持久化**：JPA（`WfCommentEntity` + `JpaCommentRepository`）、
  MyBatis（`WfCommentEntity` + `WfCommentMapper` + `MybatisCommentRepository`）
- **REST 端点**：`GET|POST /api/instances/{id}/comments`、`GET|POST /api/tasks/{id}/comments`
- **Flyway `V10__comment.sql`**：纯增量新表 `wf_comment`，**不动任何既有表**

### 设计要点

- **意见不随历史保留策略消失**：`deleteBefore` 是独立开关，**刻意不接** `HistoryRetention`。
  接上去能让代码看起来更「统一」，代价是归档需求被静默破坏 —— 而那正是本缺口要修的东西。
- **`createTime` + `seq` 双键定序**：同一毫秒写入的多条意见，顺序不能交给随机 UUID 决定。
- **`commentRepo` 可选注入**：未注入时引擎行为与 v3.19.0 完全一致（零破坏）；
  但**显式查询或写意见时快速失败**，不返回空列表骗人。
- **REST 能力探测 `supportsComments()`**：未启用意见能力的部署返回 **501**，
  而不是让引擎的 `IllegalStateException` 落到兜底的 409 —— 「这个部署没开这个功能」和
  「当前状态办不到、刷新重试」对客户端是两种完全不同的处置。

### 测试

- 新增 35 用例：`CommentTest`(11，InMemory) / `JpaCommentTest`(8) / `MybatisCommentTest`(8) /
  `RestCommentApiTest`(8)
- 关键用例「保留策略清空历史后，意见一条不少」：历史被清空，意见仍完整可读
- 本轮 `--rerun-tasks` 实测：**PASSED 469 / FAILED 0 / ERRORS 0 / SKIPPED 35**（总 504）。
  基线 434 + 新增 35 逐项吻合，可复核（跨库 35 项需 Docker）

---

## [3.19.0] - 2026-09-12

定位：**把引擎嵌进宿主**。前三版解决的是「引擎自己跑得对不对」，这一版解决的是
「引擎在别人的进程、别人的连接池、别人的事务里跑得对不对」。

> ⚠️ **修的是一个数据事故级的缺口**：引擎此前**接不进宿主的连接池** ——
> `MybatisPersistence` 私有构造 + 自建 Hikari，宿主开 `@Transactional` 调引擎时，
> 引擎从自己的池里另取一条连接，两边是**两笔独立事务** → 宿主回滚不会回滚引擎写入，
> 留下「宿主业务失败但流程已推进」的脏数据，且无法自愈。

### 新增

- **`com.workflow.tx.ExternalTransactionProvider`**：宿主事务资源 SPI（引擎保持零 Spring 依赖）。
  实现 `currentConnection()`，返回宿主当前事务的连接、无事务时返回 `null` 即可；
  Spring 侧适配器约 10 行（`TransactionSynchronizationManager` + `DataSourceUtils`）。
- **`MybatisPersistence.withDataSource(DataSource)` / `withDataSource(ds, migrate)`**：
  嵌入式集成入口 —— 用宿主的连接池，引擎不再自建；`close()` 也不会关掉宿主的池。
  第二个重载传 `false` 表示「DDL 由宿主管，不要迁移」。
- **`FlywayMigrator.migrate(DataSource, String historyTable)`**：可指定 schema history 表名。

### 修复

- **引擎写入不并入宿主事务**：`inSession` 改为三分支 —— ① 宿主事务连接
  （引擎**不提交、不回滚、不关闭**它）→ ② 引擎自身事务 → ③ 独立短事务。
- **同库集成时与宿主 Flyway 抢历史表**：`withDataSource()` 默认用引擎专属的
  `wf_schema_history`。此前两者共用 `flyway_schema_history` —— 宿主已有的 `V1__xxx`
  会让引擎的 `V1__init` 被判为「已执行」而**静默跳过建表**，或直接抛
  「Found more than one migration with version」。
- **`close()` 会关掉宿主的连接池**：改为只关引擎自建的池（按 `AutoCloseable` 语义，不绑 Hikari 类型）。

### 变更

- **HikariCP / H2 由 `implementation` 降为 `compileOnly`**：不再作为运行时依赖传给消费方。
  宿主用 Spring Boot 3.5 时它管的是 HikariCP **6.3**，而引擎带的是 **5.1.0** ——
  Maven 的 nearest-wins 会让宿主用上低版本（`NoSuchMethodError` 风险）。
  走 `withDataSource()` 的集成方式本就不需要引擎的池；独立/演示用法请自行引入连接池（见 README §5.6）。

### 测试

- 新增 `MybatisExternalTransactionTest` 4 用例：宿主事务内引擎写入对外不可见 / 宿主回滚写入一并消失 /
  宿主提交写入保留且流程可在同一事务内推进 / **对照组复现旧缺口**（未注入 provider 时宿主回滚管不到引擎写入）。
- 本轮 `--rerun-tasks` 实测：**PASSED 434 / FAILED 0 / ERRORS 0 / SKIPPED 35**（总 469，跨库需 Docker）。
- **口径更正**：`[3.18.0]` 那条记的「PASSED 355 / 总 390」是**漏统计**（少了 75 个用例），
  当时据此覆盖了 v3.17.0 的旧数字 —— 方向反了。正确基线是 v3.17.0 的 **430 / 35（总 465）**：
  本轮 `434 - 4(新增用例) = 430` 逐项吻合，可复核。

### 设计要点

- **复用宿主的连接，但不共享宿主的 `SqlSessionFactory`**：宿主的插件链里没有
  `OptimisticLockerInnerInterceptor`，共享工厂会让引擎 `@Version` 乐观锁**静默失效**
  —— 并发写冲突无人拦截，比事务问题更难发现。引擎自建工厂、只借连接。
- **引擎不碰宿主连接的 commit / rollback / close**：事务边界归宿主，引擎只把 SQL 下发到那条连接上。
- **旧入口零变化**：`init()` / `init(url, user, pass)` 与未注入 provider 时的行为都和 v3.18 完全一致。

---

## [3.18.0] - 2026-09-12

定位：**「给别人用」的最后一公里**。功能面早已完整（49 项能力 / 三套仓储 / BPMN 双向 / REST），
这一版补的是别人接手时会立刻绊倒的地方 —— 版本号、发布产物、异常契约、真库的持续验证。

> ⚠️ **行为变更（REST 状态码）**：引擎抛出的可预期失败不再一律返回 500。
> `BpmnException`（流程定义非法）→ **400**；其余 `WorkflowException` 子类
> （候选组展不出人、拿不到实例锁、批量部分失败）→ **409**。
> 此前它们全都落到兜底的 `catch (RuntimeException)` → 500 + 一条 error 日志，
> 调用方看到"服务内部错误"只能去翻服务器日志，而问题其实就摆在自己提交的输入里。
> **升级要求**：靠 500 判断"服务器故障"来触发告警的调用方需同步调整 ——
> 正确做法是判断 4xx/5xx 区间，而不是钉住 500。

### 新增

- **`com.workflow.WorkflowException`**：引擎「可预期失败」的共同基类。调用方终于能写
  `catch (WorkflowException e)` 作统一边界 —— 在此之前只能 `catch (RuntimeException)`，
  连引擎自己的空指针也一并被当成业务失败咽下去。已继承者：
  `BpmnException` / `WorkflowConflictException` / `BatchPartialFailureException` /
  `GroupResolutionException` / `LocalInstanceLocks.LockAcquisitionException`
- **`maven-publish` 发布能力**：5 个库模块产出可用坐标
  （`workflow-core` / `workflow-persistence-flyway` / `workflow-persistence-jpa` /
  `workflow-persistence-mybatis` / `workflow-rest`）。
  `publishToMavenLocal` 或 `publish`（→ `build/local-repo`）；sample 与 tests 不发布
- **`gradle.properties` 的 `projectVersion`**：版本号唯一来源

### 修复

- **文档里的坐标解析不了**：README / FEATURES 写着 `implementation("com.workflow:workflow-core:3.16.0")`，
  但构建里根本没有 `maven-publish` —— 照抄一行就卡在依赖解析
- **版本号漂移 9 个版本**：构建脚本硬编码 `3.8.0`，而项目已到 3.17.0。
  漂移能持续这么久，是因为没有任何机制把它和 CHANGELOG / 发布坐标绑在一起
- **POM scope 泄漏（消费方编译期必踩）**：`JpaPersistence` 的公开签名暴露 `EntityManager`
  （`bindCurrentEm`、`currentEm`、`inTransaction(em -> ...)`），`MybatisPersistence` 暴露
  `SqlSession` / `SqlSessionFactory`，而对应依赖声明为 `implementation` → POM 里落到 `runtime` scope。
  消费方编译自己那行 lambda 就会报 `cannot access EntityManager`。改用 `api`
- **REST 层 4 类失败被误报成 500**：见上方行为变更

### 变更

- **移除 hutool**：全 7 模块主代码与测试对 `cn.hutool` 的引用数为 **0**，
  但根构建一直把它注入每个模块、并作为 `runtime` scope 传给消费方（`hutool-all` 约 2.4 MB）——
  消费方为一份从未被调用的库白背了一个包。README 里「工具用 hutool」的宣称同步更正，
  国产化口径改为 fastjson2 + MyBatis-Plus（这两个都在真用）
- **CI 增加 nightly 跨库 job**：`cross-db` 在每日 UTC 02:00 与手动触发时跑真库套件
  （JPA×MySQL / JPA×PostgreSQL / MyBatis×MySQL / MyBatis×PostgreSQL），
  并把实际用例数写进 Job Summary —— 只报"绿"不报跑了几条是危险的，
  "跨库全绿"完全可能是 0 条用例在跑。push/PR 门禁仍用 `-PskipCrossDb=true` 保持快

### 测试

- 本轮 `--rerun-tasks` 实测：**PASSED 355 / FAILED 0 / ERRORS 0 / SKIPPED 35**（跨库，本机无 Docker）
- 真库的持续保障改由 nightly 承担；跨库用例的绿不再依赖"某人某天手动跑过一次"

### 设计要点

- **异常分界划在"谁能处理"上**：调用方可以理解、也应当处理的失败 → `WorkflowException`；
  用错 API、或引擎自己坏了 → 保持 JDK 原生异常类型不动。
  把编程错误伪装成业务失败，只会诱使调用方加个 catch 把 bug 吞掉 —— 那比不分类更糟
- **REST 里 3 个内部异常刻意不继承**：`ResourceNotFound` / `BadRequest` / `UnsupportedOperation`
  是 HTTP 状态映射的私有控制流，不属于引擎失败。把它们混进业务异常体系，
  "可预期失败"这个边界就失去意义了
- **不做全模块 `api` 化**：`fastjson2` 的 `@JSONCreator`/`@JSONField` 确实出现在 `NodeDefinition`
  等公开类型上，但注解不参与消费方编译；强行 `api` 会把 `slf4j`、`logback` 一类基础库一并推成编译期依赖，
  给调用方增加无谓的类路径负担。只在**签名真的暴露了类型**时（JPA / MyBatis 那两处）才用 `api`
- **版本号只留一个入口**：`gradle.properties`。多一个入口就多一次漂移的机会，
  而漂移是**不会被测试发现**的那类错误

---

## [3.17.0] - 2026-09-11

定位：**候选组（`candidateGroups`）组织架构支持** —— 从模型层到三套仓储完整打通，并修掉这条链上被将就过的历史缺陷。

> ⚠️ **行为变更（组展开失败）**：候选组无法展开成具体用户时，引擎现在**抛出 `GroupResolutionException`**，
> 不再"保留未展开任务 + 告警"。旧策略换来的是**静默死锁** —— `start` 返回成功、界面显示"进行中"，
> 实际谁都办不了；而它标榜的兜底路径（`transferTask`）在未展开时恰恰**走不通**（转办同样要求发起人是候选人），
> 等于承诺了一条不存在的退路。
> **升级要求**：定义里含候选组的流程**必须注入 `GroupResolver`**，否则启动即失败（这是有意的 ——
> 部署期没接组织架构属配置错误，要在实例落库之前暴露）。存量"未展开任务"请用 `adminTransferTask` 处理。

### 修复

- **ALL 会签永久死锁**：`completedApprovers.containsAll(candidate.getUserIds())` —— 组名混进候选用户后该条件**永远无法满足**，任务卡死。现按展开后的用户集合判定
- **`Candidate.ofAny/ofAll` 重复元素即崩**：内部 `Set.of(...)` 遇重复直接抛 `IllegalArgumentException`。组展开结果与显式用户极易重叠，撞上引擎就崩。改用 `LinkedHashSet` 收集
- **`candidateGroups` 组名被当成用户**：导入器把组名塞进 `userIds`，任务对任何人都不可办。现映射进独立的 `groupIds`
- **导出往返丢组**：`BpmnExporter` 只写 `userIds`，`candidateGroups` 往返后消失。现用户与组分别写回，往返对称
- **转办路径的隐性死锁**：`transferTask` 要求发起人本身是候选人，而**未展开的任务谁都转办不了**
- **`Candidate` 缺 `equals`/`hashCode`**：对象比较永远不等

### 新增

- **`Candidate.groupIds`**：候选人区分「用户」与「组」两个维度；`isUnresolved()` / `explainRejection()` 给出可定位的拒因
- **`GroupResolver`**：组织架构解析钩子 —— 引擎**不内置**组织架构存储，只留接缝
- **`CandidateExpander`**：任务创建时把组展开成**候选快照**；原始组名同时保留，供审计与「我所在组」查询
- **`GroupResolutionException`**：携带 `nodeId` + 未展开的组名，直接定位到节点，不用翻日志
- **`WorkflowEngine.adminTransferTask(taskId, toUserId, operator)`**：绕过候选人校验的管理员兜底通道；必须记录 `operator` 进审计
- **`CandidateCodec`**：`candidate_json` 统一编解码，兼容无 `groupIds` 的历史数据
- **三套仓储 + `TaskQuery` 支持按组查询**：「我所在组的待办」此前查不出来（只看 `getUserIds()`）

### 设计要点

- **失败即抛出，而不是降级告警**：无论是导入还是运行期，最危险的失败都是静默降级 —— 抛异常至少是响的。两条落地细节：① 未配 `GroupResolver` 且定义含组 → 在**实例落库之前**预检拦下（零成本、无脏数据）；② 引擎 `exclusive` 本身是事务边界，其余展开失败**整体回滚**，调用方可安全重试
- **部分静默失败最难查**：某节点有"好组 + 坏组"时不做"只丢坏组"的处理（那样 `managers` 有人可办、`broken` 无声消失），整体失败并点名是哪个组
- **组不携带策略**：策略是节点级的。"组 ALL" = 展开全员 + 节点 ALL（全员会签），"组 ANY" = 展开 + 组内任一可办。不为组引入第二套策略，也就不存在两套策略打架
- **展开结果是快照**：只在任务创建时解析一次，此后组成员变动不影响在途任务 —— 实时解析会让事后追责链漂移
- **管理员通道不做权限判断**：引擎不知道调用方的权限模型，这与不替调用方决定组织架构**是同一条边界**，鉴权属调用方责任
- **`Set.of` 的教训**：凡"把外部数据收进集合"的地方都该用 `LinkedHashSet` —— `Set.of` 撞重复即抛，而外部数据天然可能重复

### 测试

- 新增 `GroupExpansionTest`（展开 / 空组 / 无 resolver / 部分故障 / 组名自陷 / 老数据 / 管理员改派）、`CandidateCodecTest`、`BpmnGroupRoundTripTest`
- 修正 `FlowableImportCompatibilityTest` 中被固化的旧断言（把"组名当用户"当成了正确行为）
- **全量回归 0 失败**：PASSED 430 / FAILED 0 / SKIPPED 35（总 465，`--rerun-tasks` 实测）

---

## [3.16.0] - 2026-09-11

定位：**Flowable BPMN 导入兼容性加固** —— 修掉三类缺陷：导入硬失败、静默降级、静默丢弃。

> ⚠️ **行为变更（导入语义）**：带 `flowable:collection` 的 `userTask` 现在映射为 `MULTI_INSTANCE` 节点。
> 早先这类节点被当成「单人动态指派」导入 —— 会签静默退化成单人任务，流程照跑但语义错。
> 若已依赖旧行为，升级后需重新核对此类节点。

### 修复

- **`flowable:candidateGroups` / `flowable:candidateUsers` 硬失败**：导入器只认自有 `wf:candidate` 扩展，遇到 Flowable 标准属性直接抛 `BpmnException`，整份定义导不进来。现两者都映射为候选池（ANY 策略）
- **静态 `flowable:assignee="zhangsan"` 硬失败**：早先只处理 `${var}` 动态形式，静态值掉进 candidate 分支后抛错
- **多实例会签被静默降级**：`multiInstanceLoopCharacteristics` + `flowable:collection="${var}"` 此前被完全忽略，只取了同节点的 `flowable:assignee` —— 于是一个「按集合展开的会签」被导入成「单人动态指派」：**导入成功、无任何报错、流程照跑，但会签没了**
- **未知属性 / 元素静默丢弃**：`flowable:formKey` / `taskListener` / `priority` 以及 `scriptTask` 等不支持的节点，此前无声无息地消失

### 新增

- **`BpmnImportDiagnostics`**（导入诊断）：约定是「能映射的映射，不能映射的一律记下来」。`importFrom(xml, diag)` 把语义降级交给调用方决定接受 / 告警 / 拒绝；单参 `importFrom(xml)` 保持兼容，只写日志。动机：导入器最危险的失败不是抛异常而是静默降级 —— 抛异常至少是响的
- **导入侧 `multiInstanceLoopCharacteristics` 支持**：读 `flowable:collection` → `MULTI_INSTANCE`；`completionCondition` 为 `nrOfCompletedInstances >= 1` 判或签（ANY），其余（含缺省）判会签（ALL）
- **导出侧 `MULTI_INSTANCE` 支持**：`BpmnExporter` 此前对该类型抛 `UnsupportedOperationException`，现导出为 `multiInstanceLoopCharacteristics flowable:collection="${var}"` + 完成条件，导入导出**往返对称**

### 设计要点

- **`candidateGroups` 的组名原样保留，不展开**：引擎不做组织架构解析（Flowable 同样把 group 交给 `ACT_ID_` 表 + `IdentityService`）。静默丢弃是数据损失，比语义不精确更糟 —— 组名照存 + 诊断点名，需调用方展开
- **区分「真 Flowable 多实例」与「自有格式往返」靠 `flowable:collection` 的有无**：本引擎导出 `USER_TASK + candidate` 时只写 `wf:cardinality`、从不写 `flowable:collection`，两种格式不会互相误判。这条判别线是让改动安全的关键
- **`flowable:elementVariable` 不需映射**：引擎按人为单位建任务，天然具备该语义
- **顺序多实例（`isSequential="true"`）产生诊断而非报错**：引擎的 `MULTI_INSTANCE` 一次展开全部任务（并行），顺序性未保留 —— 能跑但不精确，属于该让人知道的事
- **被忽略的节点 id 参与报错**：不支持的节点跳过后，指向它的连线会让 `build()` 报「转移终点不存在」——一句让人摸不着头脑的话。现在把被忽略的节点 id 一并点出来

### 测试

- **`FlowableImportCompatibilityTest`**（14 用例）：静态 / 动态 assignee、`candidateUsers`、`candidateGroups`、assignee 与候选池并存时的优先级、`flowable:collection` 映射、或签 / 会签判定、往返对称、顺序多实例诊断、未知属性诊断、未知元素诊断、被忽略节点导致校验失败时的报错内容、无审批人来源时的错误可操作性
- **修正 `FlowableSampleImportTest` 中被固化的错误断言**：真实样本 `customer_order_flow.bpmn` 的 `edraft_submit` 曾被测成「动态 assignee 单人任务」——把静默降级当成了正确行为。现断言其为 `MULTI_INSTANCE` + `edraft_submitApprovers` + ANY，并额外断言真实样本导入**零语义降级警告**
- **全量回归 411 用例 0 失败**：PASSED 411 / FAILED 0 / SKIPPED 35（`--rerun-tasks` 实测）

---

## [3.15.0] - 2026-09-11

定位：**进生产底盘加固** —— 补齐「进程重启 / 对外暴露 / 多节点部署 / 存量迁移」四类场景下的底盘缺口。本版完成 ① / ② / ③ 三项。

### ① 超时调度重启恢复

> ⚠️ **破坏性变更（SPI 语义）**：`TimeoutScheduler.schedule(...)` 的第三个参数从**相对延时**改为**绝对到期时刻**（epoch millis）。方法签名不变，因此自定义实现仍能编译，但会把绝对时刻当成延时使用（结果近似「永不触发」）。**升级前必须检查所有 `TimeoutScheduler` 实现**。

#### 新增
- **`WorkflowEngine.recoverTimeouts()`**：扫描仍 PENDING 的任务，按 `createTime + 节点超时配置` 重算到期时刻重新注册；已过期的立即触发（异步，不阻塞调用方）。返回恢复的调度数量
- **`WorkflowEngineBuilder.autoRecoverTimeouts(boolean)`**：默认 `true`，`build()` 时自动恢复一次

#### 修复
- **超时调度重启丢失**：`TimeoutScheduler` 的注册表在内存里，进程重启即空 —— 重启前建立的待办会**静默地**永不超时，审批卡死且无人知晓（数据都还在库里，只是再也没人来触发它）
- **`wf_task.create_time` 落库错误**：JPA / MyBatis 两套仓储在 INSERT 分支写的是 `System.currentTimeMillis()`（插入时刻），而不是 `TaskInstance.createTime`（任务创建时刻）。读回路径忠实返回库里的值，所以自洽、现有测试测不出来。实际影响：`orderByCreateTime()` 退化为按插入顺序排序、并行网关同一批 fork 出的任务顺序不确定、耗时统计偏移、恢复算出的到期时刻偏移（写入耗时多少就晚多少）
  - 修正 `JpaTaskRepository` 2 处、`MybatisTaskRepository` 2 处；`JpaInstanceRepository` / `MybatisInstanceRepository` 本来用的就是 `instance.getCreateTime()`，无此问题

#### 设计要点
- **到期时刻不落库，而是派生**：`dueAt = createTime + 节点超时配置` —— 一个在 `wf_task.create_time`，一个在定义的 `nodes_json` 里，重启后可精确重算。因此**不需要新增列**（省掉一次迁移 + 三套仓储改造），也避免造出第二真相来源
- **不引入定期扫描**：启动扫描一次即可覆盖 —— 重启前建立的调度，要么重新注册、要么因已过期而立即触发；此后每个新任务在创建时正常注册
- **多节点恢复的重复触发由幂等兜底**：回调内部会重查任务状态，非 PENDING 即忽略，因此启动扫描与既有调度重叠、或多个节点同时恢复都是安全的
- **挂起的实例不恢复**：恢复只认 `RUNNING` 实例，否则「挂起」会被恢复动作立刻超时，形同虚设

#### 测试
- **`TimeoutRecoveryTest`**（InMemory）/ **`JpaTimeoutRecoveryTest`**（JPA）/ **`MybatisTimeoutRecoveryTest`**（MyBatis）：各 7 个用例，**同一组用例跑三套仓储**
  - 恢复必须重算出与建任务时**完全相同**的到期时刻（`createTime` 需真的从库里读回来 —— 这组用例正是上面那个落库 Bug 的探测器）
  - 停机期间已过期的任务被注册为「已过期」，交给调度器立即触发（补偿路径）
  - 端到端：重启后真实触发 AUTO_APPROVE，任务完成、审批人记为 `__system__`
  - 不该恢复的场景：已完成实例 / 节点未配超时 / 实例已挂起 / 关闭自动恢复
- 新增测试基建 `RecordingTimeoutScheduler`（只记录不触发 —— 断言到期时刻比睡眠若干毫秒去猜触发时间稳定得多）
- **全量回归 360 用例 0 失败**

---

### ② REST 鉴权

定位：REST 层此前**完全敞口** —— 端口一旦对外可达，任何人都能启动 / 终止 / 改派任意流程实例。本项补上可插拔鉴权。

#### 新增
- **`RequestAuthenticator`**（函数式接口，`com.workflow.rest`）：`AuthResult authenticate(RestRequest)` + 常量 `NONE`（全放行，默认值）。本模块**不引入任何安全框架** —— 引擎定位是嵌入式 jar，塞一整套安全栈进去会逼所有调用方接受它，只留一个钩子，怎么鉴权由部署方决定
- **`ApiKeyAuthenticator`**：随包提供的最小可用实现，三个静态工厂
  - `of(String... keys)` —— 默认请求头 `X-API-Key`
  - `ofHeader(String headerName, String... keys)` —— 自定义头名
  - `bearer(String... tokens)` —— 标准 `Authorization: Bearer <token>`
- **`AuthResult`**（record）：`granted` / `status` / `message`，配 `allowed()` / `unauthorized(msg)` / `forbidden(msg)`
- **`WorkflowRestApi` 第 4 个构造参数**接受鉴权器；原三参构造保留，等价于不鉴权（零配置行为不变）
- **`RestServer.readHeaders`**：把请求头交给路由层（此前只解析 method / path / body）

#### 变更
- **`RestRequest.headers` 大小写不敏感**：HTTP 规定头名不分大小写，客户端发 `x-api-key` 必须与 `X-API-Key` 等价 —— 否则就成了"文档写一种、实际要另一种"的隐坑

#### 设计要点
- **fail-closed**：鉴权器自身抛异常 → 500 且不外泄异常细节，绝不"异常即放行"；返回 `null` 视为放行（容忍懒实现），显式传 `null` 鉴权器同理
- **401 与 403 分开**：401 = 没带 / 凭证无效（该去换凭证），403 = 身份已知但无权限（该找管理员）。压成 400 / 500 会让调用方无从判断 —— 与 409 之所以重要的理由相同
- **常量时间比较**：用 `MessageDigest.isEqual`，且多密钥**不短路、全部比完**再下结论，避免用响应时间泄漏命中的是哪一个
- **构造即校验**：空密钥白名单在构造期就抛 `IllegalArgumentException`，不留"运行时全放行"的后门
- **健康检查不豁免**：`/api/health` 同样走鉴权。要匿名探针请在网关放行 —— 引擎说不出哪些端点对某个部署是"安全的"，不做特例
- **写请求先鉴权后落库**：401 之后引擎**不被触碰**（有用例专门断言"副作用为零"）
- **为什么用静态工厂而非重载构造器**：`(String...)` 与 `(String, String...)` 对最常见的 `new ApiKeyAuthenticator("k")` 是**歧义的**，编译器直接报错（实测踩到，9 个编译错误）。工厂方法名字不同，调用处一眼看得出用的哪种

#### 测试
- **`RestAuthenticationTest`**（16 用例）：401 / 403 区分、头名大小写不敏感、Bearer 前缀大小写不敏感、多密钥任一通过、fail-closed、空白名单构造失败、`null` 鉴权器放行、未配鉴权器保持零配置放行、写操作 401 后无副作用、健康检查需鉴权
- **`RestAuthHttpTest`**（5 用例）：**真 HTTP 往返** —— 无凭证 / 错凭证经 socket → 401、带凭证的请求头确实被传输层捞到并放行、被拒的写请求不产生副作用、带凭证的启动请求正常创建实例
  - 特意写在真 socket 上而非直接调 API：头是**传输层**解析的，"我构造的 `RestRequest` 里有这个头"证明不了客户端能把它送到
- **全量回归（`gradle build --rerun-tasks`）：391 PASSED / 0 FAILED / 35 SKIPPED**（跳过的是跨库 Testcontainers 套件，本机 Docker 未启用）

### ③ 集群乐观锁（CAS）

多节点部署下，两个节点同时改写同一实例行会互相覆盖 —— 会签场景最典型：两个审批人同时点通过，一方的写入凭空消失，另一方永远不知道。本项给运行态表引入版本号 + CAS。

#### 新增
- **迁移 `V9__optimistic_lock.sql`**：`wf_instance` / `wf_task` 各加 `revision BIGINT NOT NULL DEFAULT 0`
- **`JpaPersistence.asConflictIfOptimisticLock(ex, conflictId)`**：顺 cause 链把乐观锁冲突统一转成 `WorkflowConflictException`

#### 变更
- **JPA**：`WfInstanceEntity` / `WfTaskEntity` 加 `@Version`；两仓储 `rebuild` 改为从 `e.getRevision()` 回读（原先硬编码 `0L`）
- **MyBatis**：两实体加 `@Version`；`MybatisPersistence` 注册 `OptimisticLockerInnerInterceptor`（此前**一个拦截器都没注册**，`@Version` 仅仅是个普通字段）
- **`JpaPersistence.commitAndUnbind()`**：提交点的冲突同样接住
- **迁移编号取 V9 而非 V8**：V8 已被 `workflow-persistence-mybatis` 模块自带的 `V8__add_arrival_for_loop_support.sql` 占用

#### 修复
- **共享事务下的乐观锁冲突逃逸**：CAS 条件在 flush 时判定，而共享事务（引擎 exclusive 段、跨仓储合并事务）的 flush + commit 都发生在调用方手里 —— 不在 `JpaPersistence.commitAndUnbind()` 转换，`conflictRetries` 的重试逻辑**永不触发**，一次寻常的并发冲突会直接冒泡成 500
  - 且必须**顺 cause 链**找：Hibernate 提交失败抛的是 `RollbackException`，真正的 `OptimisticLockException` / `StaleObjectStateException` 藏在 cause 里；只判最外层会漏掉**全部**提交期冲突
- **MyBatis 乐观锁插件装载方式**：`OptimisticLockerInnerInterceptor` **不是** MyBatis 原生 `Interceptor`，必须先由 `MybatisPlusInterceptor` 包一层再 `configuration.addInterceptor(...)`；直接挂则编译期即报类型不兼容
- **V8 迁移号撞号**：两个模块各有一份 `V8__*.sql`，Flyway 扫描合并 classpath 后抛 `Found more than one migration with version 8`，导致 41 个持久化用例集体 `initializationError`

#### 测试
- **`OptimisticLockTest`**（2 用例，跨三套仓储）：
  - `revisionAdvancesOnEveryWrite`：三仓储版本号 1→2→3。这条看着平凡，实为分水岭 —— 漏 `@Version`、漏注册插件、漏迁移列，写回都会**静默成功**、版本号纹丝不动
  - `concurrentWritersOnSameRevisionExactlyOneWins`：`CyclicBarrier` 把两个线程卡在"已读完、尚未写"，JPA 侧用 `bindCurrentEm` 保证读写同事务 —— 否则 `save` 内部会重查库拿到最新版本、条件恒成立、CAS 永不触发，测试将以"两个都成功"的**假绿**通过。实测：恰好 1 成功 + 1 冲突
- 内存仓储的真实并发**有意不测**：其 CAS 是"检查后写入"两步、非原子，单 JVM 的并发保护在引擎 `LocalInstanceLocks` 那层
- **全量回归（`gradle build --rerun-tasks`）：393 PASSED / 0 FAILED / 35 SKIPPED**

### ④ 批量迁移

#### 新增
- **`IWorkflowEngine#migrateInstances(instanceIds, targetProcessKey, targetVersion, nodeMapping, operator)`**
  —— **逐实例独立事务**：每个实例各自提交，某个失败不回滚已成功的那些，失败仅记入返回结果的 `failures`
- 复用既有 `BatchResult` / `BatchResult.FailureDetail`（与 `batchTerminateInstances` 同一套结果类型）

#### 语义差异（有意为之）
- `batchTerminateInstances`：**全或无** —— 有失败即抛 `BatchPartialFailureException` 让整个事务回滚
- `migrateInstances`：**逐个提交、部分成功保留** —— 批量迁移的诉求是"尽量多迁成功"，
  运维要的是"哪几个没成、各自为什么"，而非拿到第一个异常、剩下的动没动全靠猜

#### 测试
- **`BatchMigrationTest`**（4 用例）从两侧夹住"独立事务"这条语义：失败实例**之前**的成果必须保住（防连坐回滚）、
  失败实例**之后**的照常处理（防一处失败就中断整批）—— 顺序 `[成功, 失败, 成功]`，
  终结中间那个实例使其非 RUNNING，从而必然迁移失败
- 另覆盖：全部成功、未知实例 id 单独记失败、空列表
- **全量回归（`gradle build --rerun-tasks`）：397 PASSED / 0 FAILED / 35 SKIPPED**

### 迁移脚本归一

- `V8__add_arrival_for_loop_support.sql` 原先错放在 `workflow-persistence-mybatis` 模块自己的 `resources` 下，
  已**原样**挪回 `workflow-persistence-flyway`（mybatis 的 `src/main/resources/db` 整个删除，build 残留同步清理）
- **一个字节都没改**：Flyway 的 checksum 只认内容，改注释会让存量库校验失败；而 `script` 路径
  （`db/migration/xxx.sql`）不含模块名，故移动本身不影响已应用的记录
- 至此迁移脚本只有一个家 —— 版本号才靠得住，不会再出现两处各一份 V8 的撞号

---

## [3.14.0] - 2026-09-11

定位：**拓扑自省（getBpmnModel 等价能力）**——只读视图暴露流程定义的节点/连线与运行实例的当前 Token 位置，用于流程图高亮、待办显示、审批路径展示。

### 新增
- **`getTopology(processKey, version)`**：返回 `TopologyView`（流程 key/版本/名称 + 节点 + 连线）；`version < 0` 取最新版
- **`getInstanceTopology(instanceId)`**：返回 `InstanceTopologyView`（基础拓扑 + `activeNodeIds` 当前 Token 位置 + `completedNodeIds` 历史路径 + 实例状态）
- **`com.workflow.topology` 包**：`TopologyView` / `NodeView` / `TransitionView` / `InstanceTopologyView`，全部只读、不可变集合
- **`NodeView`**：`id` / `name` / `type` / `userIds`（审批人列表）/ `assigneeVariable`（动态 assignee）/ `delegateKey`（serviceTask）；只暴露必要字段，不暴露 `Candidate` 内部结构

### 设计要点
- 直接从 `ProcessDefinition` 构建，不依赖 BPMN XML 解析
- 返回不可变集合，可序列化为 JSON 供前端渲染流程图
- 与 Flowable `repositoryService.getBpmnModel()` 能力对齐（更轻量）

### 测试
- **`TopologyViewTest`**（InMemory）：6 个用例（基本拓扑 / 条件网关连线 / 动态 assignee 与 serviceTask 字段 / 实例高亮 / `version=-1` 最新版 / 不存在抛异常）
- **`JpaTopologyViewTest`**（JPA）：2 个用例
- **`MybatisTopologyViewTest`**（MyBatis）：2 个用例
- **全量回归 339/339 通过**，0 失败

### 设计文档
- `docs/TOPOLOGY_VIEW_DESIGN.md`

### OA 能力对标进度（9/9 全部完成 🎉）
- ✅ #1 多实例会签/或签（v3.7.0）
- ✅ #2 加签/减签（v3.7.0）
- ✅ #3 并行逐支跳转（v3.7.0）
- ✅ #4 循环回边（v3.9.0）
- ✅ #5 动态 assignee（v3.10.0）
- ✅ #6 serviceTask 自动节点（v3.11.0）
- ✅ #7 Flowable 导入适配层（v3.12.0）
- ✅ #8 运行中实例版本迁移（v3.13.0）
- ✅ **#9 getBpmnModel 拓扑自省（v3.14.0）** ← 本轮完成，OA 能力对照表全部补齐

---

## [3.13.0] - 2026-09-11

定位：**运行中实例版本迁移**——支持将运行中的旧版本实例迁移到新版本流程定义，节点映射 + 类型兼容性校验。

### 新增
- **`migrateInstance` API**：`IWorkflowEngine.migrateInstance(instanceId, targetProcessKey, targetVersion, nodeMapping, operator)`
- **节点类型兼容性校验**：USER_TASK→USER_TASK、GATEWAY→GATEWAY，不允许跨类型迁移
- **节点映射**：`Map<String, String>` 旧节点 ID → 新节点 ID，未映射的节点必须在新版中 ID 相同
- **审计事件**：`AuditEventType.INSTANCE_MIGRATED`

### 变更
- **`WorkflowEngine` 反射更新 final 字段**：新增 `setFinal` 工具方法，用于迁移场景更新 `processKey`/`processVersion`/`currentNodeId`

### 测试
- **`InstanceMigrationTest`**（InMemory）：6 个用例（基本迁移、最新版、类型不兼容、版本不存在、非 RUNNING、节点映射）
- **`JpaInstanceMigrationTest`**（JPA）：1 个用例（基本迁移后继续推进）
- **`MybatisInstanceMigrationTest`**（MyBatis）：1 个用例（同上）
- **全量回归 327/327 通过**：InMemory 279 + JPA 40 + MyBatis 40（含跨库一致性），0 失败

### 设计文档
- `docs/INSTANCE_MIGRATION_DESIGN.md`：实例迁移设计方案，含 API 设计、节点映射、类型兼容性、在途任务处理策略

### OA 能力对标进度
- ✅ #1 多实例会签/或签（v3.7.0）
- ✅ #2 加签/减签（v3.7.0）
- ✅ #3 并行逐支跳转（v3.7.0）
- ✅ #4 循环回边（v3.9.0）
- ✅ #5 动态 assignee（v3.10.0）
- ✅ #6 serviceTask 自动节点（v3.11.0）
- ✅ #7 Flowable 导入适配层（v3.12.0）
- ✅ **#8 运行中实例版本迁移（v3.13.0）** ← 本轮完成
-  #9 getBpmnModel 拓扑自省（待补）

---

## [3.12.0] - 2026-09-11