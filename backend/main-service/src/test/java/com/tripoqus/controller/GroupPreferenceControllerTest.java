package com.tripoqus.controller;

import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.service.GroupPreferenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class GroupPreferenceControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private GroupPreferenceService groupPreferenceService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void updatePreferencesShouldReturnNoContentAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        doNothing().when(groupPreferenceService)
            .updatePreferences(eq(actorUserId), eq(groupId), any(UpdatePreferencesRequest.class));

        String requestBody = """
            {
              "maxBudget": 1500.00,
              "preferredPace": "MODERATE",
              "preferredTransport": "WALKING",
              "tags": [
                {
                  "tagName": "museum",
                  "weight": 4.50
                },
                {
                  "tagName": "gastronomy",
                  "weight": 3.00
                }
              ]
            }
            """;

        mockMvc.perform(put("/api/v1/groups/{groupId}/preferences", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isNoContent());

        verify(groupPreferenceService)
            .updatePreferences(eq(actorUserId), eq(groupId), any(UpdatePreferencesRequest.class));
    }

    @Test
    void updatePreferencesShouldReturnUnauthorizedWithoutJwt() throws Exception {
        UUID groupId = UUID.randomUUID();

        mockMvc.perform(put("/api/v1/groups/{groupId}/preferences", groupId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(groupPreferenceService);
    }

    @Test
    void updatePreferencesShouldReturnBadRequestWhenPayloadIsInvalid() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        String invalidRequestBody = """
            {
              "maxBudget": -50.00,
              "preferredPace": "MODERATE",
              "preferredTransport": "WALKING",
              "tags": [
                {
                  "tagName": "museum",
                  "weight": 6.00
                }
              ]
            }
            """;

        mockMvc.perform(put("/api/v1/groups/{groupId}/preferences", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidRequestBody))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(groupPreferenceService);
    }

    @Test
    void getGroupPreferenceSummaryShouldReturnOkWithSummary() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        Map<String, BigDecimal> interestScores = new LinkedHashMap<>();
        interestScores.put("museum", new BigDecimal("4.50"));
        interestScores.put("gastronomy", new BigDecimal("3.00"));

        GroupPreferenceSummaryResponse response = new GroupPreferenceSummaryResponse(
            groupId,
            3,
            new BigDecimal("1000.00"),
            new BigDecimal("2000.00"),
            new BigDecimal("1500.00"),
            interestScores,
            PreferredPace.MODERATE,
            TransportMode.WALKING
        );

        when(groupPreferenceService.getGroupPreferenceSummary(actorUserId, groupId))
            .thenReturn(response);

        mockMvc.perform(get("/api/v1/groups/{groupId}/preferences/summary", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.groupId").value(groupId.toString()))
            .andExpect(jsonPath("$.activeMemberCount").value(3))
            .andExpect(jsonPath("$.minBudget").value(1000.00))
            .andExpect(jsonPath("$.maxBudget").value(2000.00))
            .andExpect(jsonPath("$.averageBudget").value(1500.00))
            .andExpect(jsonPath("$.interestScores.museum").value(4.50))
            .andExpect(jsonPath("$.preferredPace").value("MODERATE"))
            .andExpect(jsonPath("$.preferredTransport").value("WALKING"));

        verify(groupPreferenceService).getGroupPreferenceSummary(actorUserId, groupId);
    }

    @Test
    void getGroupPreferenceSummaryShouldReturnForbiddenWhenServiceRejectsAccess() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        when(groupPreferenceService.getGroupPreferenceSummary(actorUserId, groupId))
            .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));

        mockMvc.perform(get("/api/v1/groups/{groupId}/preferences/summary", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isForbidden());

        verify(groupPreferenceService).getGroupPreferenceSummary(actorUserId, groupId);
    }
}