package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OutboxAdminService {

    private final OutboxMapper mapper;

    public List<OutboxMessage> failed(String producer, int page, int pageSize) {
        validateProducer(producer);
        int limit = Math.max(1, Math.min(200, pageSize));
        int offset = Math.multiplyExact(Math.max(0, page), limit);
        return mapper.selectFailed(producer, limit, offset);
    }

    public boolean replay(String producer, long id) {
        validateProducer(producer);
        return mapper.replayFailed(id, producer, LocalDateTime.now()) == 1;
    }

    private static void validateProducer(String producer) {
        if (producer == null || producer.isBlank()) {
            throw new IllegalArgumentException("producer 不能为空");
        }
    }
}
