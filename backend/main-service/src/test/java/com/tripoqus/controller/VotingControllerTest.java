package com.tripoqus.controller;

import com.tripoqus.dto.request.CastVoteRequest;
import com.tripoqus.dto.request.CreateVoteRequest;
import com.tripoqus.dto.response.VoteResponse;
import com.tripoqus.entity.enums.VoteChoice;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.service.VotingService;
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

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class VotingControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private VotingService votingService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void createVoteShouldReturnCreatedAndPassJwtSubject() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        UUID placeId = UUID.randomUUID();

        VoteResponse response = buildResponse(voteId, groupId, placeId, actorId, VoteStatus.ACTIVE, 0, 0, null);
        when(votingService.createVote(eq(actorId), eq(groupId), any(CreateVoteRequest.class)))
            .thenReturn(response);

        String body = """
            {
              "baseRouteVersion": 2,
              "dayNumber": 1,
              "voteType": "ADD_PLACE",
              "targetPlaceId": "%s",
              "targetStopId": null
            }
            """.formatted(placeId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/votes", groupId)
                .with(jwt().jwt(j -> j.subject(actorId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(voteId.toString()))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.requiredMajorityCount").value(2));

        verify(votingService).createVote(eq(actorId), eq(groupId), any(CreateVoteRequest.class));
    }

    @Test
    void createVoteShouldReturnUnauthorizedWithoutJwt() throws Exception {
        UUID groupId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/groups/{groupId}/votes", groupId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(votingService);
    }

    @Test
    void getActiveVoteShouldReturnNoContentWhenEmpty() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        when(votingService.getActiveVote(actorId, groupId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/groups/{groupId}/votes/active", groupId)
                .with(jwt().jwt(j -> j.subject(actorId.toString()))))
            .andExpect(status().isNoContent());

        verify(votingService).getActiveVote(actorId, groupId);
    }

    @Test
    void castVoteShouldReturnOkWithJobIdWhenApproved() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();
        UUID placeId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        VoteResponse response = buildResponse(voteId, groupId, placeId, actorId, VoteStatus.APPROVED, 2, 0, jobId);
        when(votingService.castVote(eq(actorId), eq(groupId), eq(voteId), any(CastVoteRequest.class)))
            .thenReturn(response);

        mockMvc.perform(post("/api/v1/groups/{groupId}/votes/{voteId}/cast", groupId, voteId)
                .with(jwt().jwt(j -> j.subject(actorId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "choice": "APPROVE"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.recalculationJobId").value(jobId.toString()));

        verify(votingService).castVote(eq(actorId), eq(groupId), eq(voteId), any(CastVoteRequest.class));
    }

    @Test
    void castVoteShouldReturnConflictOnDuplicateOrStaleVersion() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID voteId = UUID.randomUUID();

        when(votingService.castVote(eq(actorId), eq(groupId), eq(voteId), any(CastVoteRequest.class)))
            .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "User has already voted"));

        mockMvc.perform(post("/api/v1/groups/{groupId}/votes/{voteId}/cast", groupId, voteId)
                .with(jwt().jwt(j -> j.subject(actorId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "choice": "REJECT"
                    }
                    """))
            .andExpect(status().isConflict());
    }

    private VoteResponse buildResponse(
        UUID voteId,
        UUID groupId,
        UUID placeId,
        UUID initiatorId,
        VoteStatus status,
        int approveCount,
        int rejectCount,
        UUID recalculationJobId
    ) {
        OffsetDateTime now = OffsetDateTime.now();
        return new VoteResponse(
            voteId,
            groupId,
            UUID.randomUUID(),
            2,
            1,
            VoteType.ADD_PLACE,
            placeId,
            "Ayasofya",
            null,
            initiatorId,
            List.of(initiatorId, UUID.randomUUID(), UUID.randomUUID()),
            3,
            2,
            approveCount,
            rejectCount,
            status,
            now.plusMinutes(9),
            540L,
            status == VoteStatus.ACTIVE ? null : now,
            now,
            recalculationJobId,
            List.of()
        );
    }
}