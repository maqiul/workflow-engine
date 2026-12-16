package com.workflow.persistence.mybatis.repository;

import com.workflow.persistence.mybatis.MybatisPersistence;
import com.workflow.persistence.mybatis.entity.WfEventEntity;
import com.workflow.persistence.mybatis.mapper.WfEventMapper;
import com.workflow.repository.EventRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * MyBatis 版事件仓储
 */
public class MybatisEventRepository implements EventRepository {

    private final MybatisPersistence mybatis;

    public MybatisEventRepository(MybatisPersistence mybatis) {
        this.mybatis = mybatis;
    }

    @Override
    public void saveMessageEvent(String instanceId, String nodeId, String messageName, String correlationKey) {
        String key = messageName + ":" + correlationKey;
        mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            WfEventEntity entity = mapper.findByKey(instanceId, nodeId);
            if (entity == null) {
                entity = new WfEventEntity();
                entity.setInstanceId(instanceId);
                entity.setNodeId(nodeId);
                entity.setEventType("MESSAGE");
                entity.setMessageKey(key);
                mapper.insert(entity);
            } else {
                entity.setEventType("MESSAGE");
                entity.setMessageKey(key);
                mapper.update(entity);
            }
            return null;
        });
    }

    @Override
    public List<String> triggerMessageEvent(String messageName, String correlationKey) {
        String key = messageName + ":" + correlationKey;
        return mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            List<WfEventEntity> list = mapper.findByMessageKey("MESSAGE", key);
            // 逐行条件 DELETE，影响行数即认领判据（与 cancelTimer 同款）：
            // 忽略返回值的 find+delete 在并发双触发时会把同一行报给两方
            List<String> claimed = new ArrayList<>();
            for (WfEventEntity e : list) {
                if (mapper.deleteByKey(e.getInstanceId(), e.getNodeId()) > 0) {
                    claimed.add(e.getInstanceId());
                }
            }
            return claimed;
        });
    }

    @Override
    public void saveSignalEvent(String instanceId, String nodeId, String signalName) {
        mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            WfEventEntity entity = mapper.findByKey(instanceId, nodeId);
            if (entity == null) {
                entity = new WfEventEntity();
                entity.setInstanceId(instanceId);
                entity.setNodeId(nodeId);
                entity.setEventType("SIGNAL");
                entity.setSignalName(signalName);
                mapper.insert(entity);
            } else {
                entity.setEventType("SIGNAL");
                entity.setSignalName(signalName);
                mapper.update(entity);
            }
            return null;
        });
    }

    @Override
    public List<String> triggerSignalEvent(String signalName) {
        return mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            List<WfEventEntity> list = mapper.findBySignalName("SIGNAL", signalName);
            List<String> claimed = new ArrayList<>();
            for (WfEventEntity e : list) {
                if (mapper.deleteByKey(e.getInstanceId(), e.getNodeId()) > 0) {
                    claimed.add(e.getInstanceId());
                }
            }
            return claimed;
        });
    }

    @Override
    public void saveTimerEvent(String instanceId, String nodeId, Instant triggerTime, boolean interrupting) {
        mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            WfEventEntity entity = mapper.findByKey(instanceId, nodeId);
            if (entity == null) {
                entity = new WfEventEntity();
                entity.setInstanceId(instanceId);
                entity.setNodeId(nodeId);
                entity.setEventType("TIMER");
                entity.setTriggerTime(triggerTime.toEpochMilli());
                entity.setInterrupting(interrupting);
                mapper.insert(entity);
            } else {
                entity.setEventType("TIMER");
                entity.setTriggerTime(triggerTime.toEpochMilli());
                entity.setInterrupting(interrupting);
                mapper.update(entity);
            }
            return null;
        });
    }

    @Override
    public List<TimerEvent> getExpiredTimers(Instant now) {
        return mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            return mapper.findExpiredTimers("TIMER", now.toEpochMilli()).stream()
                    .map(e -> new TimerEvent(e.getInstanceId(), e.getNodeId(),
                            Boolean.TRUE.equals(e.getInterrupting())))
                    .collect(Collectors.toList());
        });
    }

    @Override
    public boolean cancelTimer(String instanceId, String nodeId) {
        // DELETE 的影响行数即认领判据：并发双删只有一侧拿到 1 行
        return mybatis.inSession(session -> session.getMapper(WfEventMapper.class)
                .deleteByKey(instanceId, nodeId)) > 0;
    }

    @Override
    public void cancelEvents(String instanceId) {
        mybatis.inSession(session -> {
            WfEventMapper mapper = session.getMapper(WfEventMapper.class);
            mapper.deleteByInstanceId(instanceId);
            return null;
        });
    }
}
