package com.trustworthyq.core.collection.dto;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class AgentResponseTest {
    private final UUID request = UUID.randomUUID();
    private final UUID implementation = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();

    @Test
    void initialCountFrameIsAcceptedAndOtherEmptyBatchesStayInvalid() {
        assertThat(new AgentResponse(request, implementation, source, 0L,
                AgentResponse.Status.BATCH, List.of(), null, 60L).isValid()).isTrue();
        assertThat(new AgentResponse(request, implementation, source, 0L,
                AgentResponse.Status.BATCH, List.of(), null).isValid()).isFalse();
        assertThat(new AgentResponse(request, implementation, source, 1L,
                AgentResponse.Status.BATCH, List.of(), null, 60L).isValid()).isFalse();
        assertThat(new AgentResponse(request, implementation, source, 0L,
                AgentResponse.Status.BATCH, List.of(), null, -1L).isValid()).isFalse();
        assertThat(new AgentResponse(request, implementation, source, 2L,
                AgentResponse.Status.COMPLETED, List.of(), null, 60L).isValid()).isTrue();
    }
}
