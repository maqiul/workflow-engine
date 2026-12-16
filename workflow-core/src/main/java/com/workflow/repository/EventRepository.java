package com.workflow.repository;

import java.time.Instant;
import java.util.List;

/**
 * 事件仓储接口
 * 
 * 管理流程中的事件等待和触发：
 * - 消息事件：等待外部消息，通过 correlationKey 匹配
 * - 信号事件：广播式，多个实例可以监听
 * - 定时器事件：基于时间的触发
 */
public interface EventRepository {
    
    /**
     * 保存等待中的消息事件
     * 
     * @param instanceId 流程实例 ID
     * @param nodeId 节点 ID
     * @param messageName 消息名称
     * @param correlationKey 关联键（用于匹配消息到实例）
     */
    void saveMessageEvent(String instanceId, String nodeId, String messageName, String correlationKey);
    
    /**
     * 触发消息事件
     * 
     * @param messageName 消息名称
     * @param correlationKey 关联键
     * @return 匹配到的实例 ID 列表（可能为空）
     */
    List<String> triggerMessageEvent(String messageName, String correlationKey);
    
    /**
     * 保存等待中的信号事件
     * 
     * @param instanceId 流程实例 ID
     * @param nodeId 节点 ID
     * @param signalName 信号名称
     */
    void saveSignalEvent(String instanceId, String nodeId, String signalName);
    
    /**
     * 触发信号事件
     * 
     * @param signalName 信号名称
     * @return 匹配到的实例 ID 列表（可能为空）
     */
    List<String> triggerSignalEvent(String signalName);
    
    /**
     * 保存等待中的定时器事件
     * 
     * @param instanceId 流程实例 ID
     * @param nodeId 节点 ID
     * @param triggerTime 触发时间
     * @param interrupting 是否中断任务
     */
    void saveTimerEvent(String instanceId, String nodeId, Instant triggerTime, boolean interrupting);
    
    /**
     * 获取到期的定时器事件
     * 
     * @param now 当前时间
     * @return 到期的定时器事件列表
     */
    List<TimerEvent> getExpiredTimers(Instant now);
    
    /**
     * 取消（消费）指定的定时器事件，返回<b>本次调用是否真正删掉了行</b>。
     *
     * <p>返回值让「删除」兼作<b>原子认领</b>：多节点同时扫描到期定时器时，
     * 谁拿到 {@code true} 谁独占触发权，拿到 {@code false} 的节点必须跳过 ——
     * 否则非中断定时器会被两个节点各推进一次（根锁只在本 JVM 内串行，跨节点无效）。
     * 调用方把本方法放在与业务变更同一事务内，失败回滚时定时器行复活、下轮可重试。
     *
     * @param instanceId 流程实例 ID
     * @param nodeId 节点 ID
     * @return true = 本次删除生效（认领成功）；false = 行不存在或已被他人消费
     */
    boolean cancelTimer(String instanceId, String nodeId);
    
    /**
     * 取消实例的所有事件（当流程结束或任务完成时调用）
     * 
     * @param instanceId 流程实例 ID
     */
    void cancelEvents(String instanceId);
    
    /**
     * 定时器事件
     */
    record TimerEvent(String instanceId, String nodeId, boolean interrupting) {}
}
