package com.tripoqus.controller;

import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.service.GroupInviteService;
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
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class GroupInviteControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private GroupInviteService groupInviteService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void createInviteShouldReturnCreatedAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID inviteId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        GroupInviteResponse response = new GroupInviteResponse(
            inviteId,
            groupId,
            "INVITE-CODE-123",
            actorUserId,
            15,
            0,
            now.plusHours(48),
            false,
            null,
            now
        );

        when(groupInviteService.createInvite(eq(actorUserId), eq(groupId), isNull()))
            .thenReturn(response);

        mockMvc.perform(post("/api/v1/groups/{groupId}/invites", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(inviteId.toString()))
            .andExpect(jsonPath("$.groupId").value(groupId.toString()))
            .andExpect(jsonPath("$.inviteCode").value("INVITE-CODE-123"))
            .andExpect(jsonPath("$.maxUses").value(15));

        verify(groupInviteService).createInvite(eq(actorUserId), eq(groupId), isNull());
    }

    @Test
    void createInviteShouldReturnUnauthorizedWithoutJwt() throws Exception {
        UUID groupId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/groups/{groupId}/invites", groupId))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(groupInviteService);
    }

    @Test
    void revokeInviteShouldReturnNoContentForAuthorizedAdmin() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        String inviteCode = "INVITE-CODE-123";

        doNothing().when(groupInviteService).revokeInvite(actorUserId, groupId, inviteCode);

        mockMvc.perform(delete("/api/v1/groups/{groupId}/invites/{inviteCode}", groupId, inviteCode)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isNoContent());

        verify(groupInviteService).revokeInvite(actorUserId, groupId, inviteCode);
    }

    @Test
    void revokeInviteShouldReturnForbiddenWhenServiceRejectsNonAdmin() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        String inviteCode = "INVITE-CODE-123";

        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required"))
            .when(groupInviteService).revokeInvite(actorUserId, groupId, inviteCode);

        mockMvc.perform(delete("/api/v1/groups/{groupId}/invites/{inviteCode}", groupId, inviteCode)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isForbidden());

        verify(groupInviteService).revokeInvite(actorUserId, groupId, inviteCode);
    }

    @Test
    void joinGroupShouldReturnOkWithMemberDetails() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        GroupMemberResponse response = new GroupMemberResponse(
            memberId,
            actorUserId,
            "Batuhan Test",
            null,
            GroupMemberRole.MEMBER,
            GroupMemberStatus.ACTIVE,
            OffsetDateTime.now()
        );

        when(groupInviteService.joinGroup(eq(actorUserId), any(JoinGroupRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "inviteCode": "INVITE-CODE-123"
            }
            """;

        mockMvc.perform(post("/api/v1/groups/join")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.memberId").value(memberId.toString()))
            .andExpect(jsonPath("$.userId").value(actorUserId.toString()))
            .andExpect(jsonPath("$.role").value("MEMBER"))
            .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(groupInviteService).joinGroup(eq(actorUserId), any(JoinGroupRequest.class));
    }

    @Test
    void joinGroupShouldReturnBadRequestWhenPayloadIsInvalid() throws Exception {
        UUID actorUserId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/groups/join")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(groupInviteService);
    }
}