package com.ahmtcnmn.manager.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.ahmtcnmn.manager.common.exceptionController.ResourceNotFoundException;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.model.InventorySnapshot;
import com.ahmtcnmn.manager.repository.AgentRepository;
import com.ahmtcnmn.manager.repository.FindingRepository;
import com.ahmtcnmn.manager.repository.InventorySnapshotRepository;
import com.ahmtcnmn.manager.repository.SoftwareItemRepository;
import com.ahmtcnmn.manager.service.ApiKey.ApiKeyInterceptor;
import com.ahmtcnmn.manager.service.ApiKey.GenerateApiKey;
import com.ahmtcnmn.manager.service.Rules.RuleService;

/** Agent iptali: key geçersizleşir, bulgu ve envanter silinir, olay geçmişi kalır (Spring ve veritabanı olmadan). */
@ExtendWith(MockitoExtension.class)
class AgentRevokeTest {

    @Mock AgentRepository agentRepository;
    @Mock GenerateApiKey generateApiKey;
    @Mock RuleService ruleService;
    @Mock FindingRepository findingRepository;
    @Mock InventorySnapshotRepository snapshotRepository;
    @Mock SoftwareItemRepository itemRepository;
    @InjectMocks AgentService agentService;

    private static Agent agent(Long id, String hostname) {
        Agent a = new Agent();
        a.setId(id);
        a.setHostname(hostname);
        a.setApiKeyHash("hash-" + id);
        a.setInventoryHash("inv");
        a.setCreatedAt(Instant.EPOCH);
        return a;
    }

    private static InventorySnapshot snapshot(Long id) {
        InventorySnapshot s = new InventorySnapshot();
        s.setId(id);
        return s;
    }

    @Test
    void revokeDeletesFindingsAndInventoryAndMarksAgent() {
        Agent a = agent(2L, "test-1");
        when(agentRepository.findByIdAndRevokedAtIsNull(2L)).thenReturn(Optional.of(a));
        when(snapshotRepository.findByAgentIdOrderByReceivedAtDescIdDesc(2L)).thenReturn(List.of(snapshot(3L), snapshot(1L)));

        agentService.revokeAgent(2L);

        verify(findingRepository).deleteByAgentId(2L);
        verify(itemRepository).deleteBySnapshotIds(List.of(3L, 1L));
        verify(snapshotRepository).deleteAllById(List.of(3L, 1L));
        verify(agentRepository).save(a);
        assertNotNull(a.getRevokedAt());
        assertNull(a.getInventoryHash());
        // Aynı sunucu aynı adla yeniden kaydedilebilsin (hostname unique)
        assertEquals("test-1 (revoked #2)", a.getHostname());
    }

    @Test
    void revokeWithoutInventorySkipsSnapshotDelete() {
        when(agentRepository.findByIdAndRevokedAtIsNull(5L)).thenReturn(Optional.of(agent(5L, "web")));
        when(snapshotRepository.findByAgentIdOrderByReceivedAtDescIdDesc(5L)).thenReturn(List.of());

        agentService.revokeAgent(5L);

        verify(itemRepository, never()).deleteBySnapshotIds(any());
        verify(snapshotRepository, never()).deleteAllById(any());
    }

    @Test
    void unknownOrAlreadyRevokedAgentIs404AndNothingIsDeleted() {
        when(agentRepository.findByIdAndRevokedAtIsNull(9L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> agentService.revokeAgent(9L));
        verify(findingRepository, never()).deleteByAgentId(anyLong());
        verify(agentRepository, never()).save(any());
    }

    @Test
    void revokedKeyIsRejectedWith401() throws Exception {
        // Repository yalnız iptal edilmemiş agent'ı döner; iptal edilmiş key boş sonuç verir
        when(agentRepository.findByApiKeyHashAndRevokedAtIsNull(any())).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-KEY", "eski-key");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(new ApiKeyInterceptor(agentRepository).preHandle(request, response, new Object()));
        assertEquals(401, response.getStatus());
    }

    @Test
    void activeKeyIsAccepted() throws Exception {
        Agent a = agent(4L, "MTM-AGENT");
        when(agentRepository.findByApiKeyHashAndRevokedAtIsNull(any())).thenReturn(Optional.of(a));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-KEY", "yeni-key");

        assertTrue(new ApiKeyInterceptor(agentRepository).preHandle(request, new MockHttpServletResponse(), new Object()));
        assertEquals(a, request.getAttribute("authenticatedAgent"));
    }
}
