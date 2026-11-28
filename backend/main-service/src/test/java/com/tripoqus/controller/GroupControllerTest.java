package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.service.GroupService;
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

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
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
class GroupControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private GroupService groupService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void createGroupShouldReturnCreatedAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        LocalDate startDate = LocalDate.now().plusDays(5);
        LocalDate endDate = LocalDate.now().plusDays(10);

        GroupResponse response = buildGroupResponse(groupId, actorUserId, startDate, endDate);
        when(groupService.createGroup(eq(actorUserId), any(CreateGroupRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "name": "Barcelona Tatili",
              "description": "Yaz tatili planı",
              "destinationName": "Barcelona",
              "destinationLatitude": 41.3874,
              "destinationLongitude": 2.1686,
              "startDate": "%s",
              "endDate": "%s",
              "dailyStartTime": "09:00:00",
              "dailyEndTime": "21:00:00",
              "timezone": "Europe/Madrid",
              "baseCurrency": "EUR",
              "maxMembers": 8
            }
            """.formatted(startDate, endDate);

        mockMvc.perform(post("/api/v1/groups")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(groupId.toString()))
            .andExpect(jsonPath("$.name").value("Barcelona Tatili"))
            .andExpect(jsonPath("$.status").value("PLANNING"));

        verify(groupService).createGroup(eq(actorUserId), any(CreateGroupRequest.class));
    }

    @Test
    void createGroupShouldReturnUnauthorizedWithoutJwt() throws Exception {
        mockMvc.perform(post("/api/v1/groups")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(groupService);
    }

    @Test
    void createGroupShouldReturnBadRequestWhenPayloadIsInvalid() throws Exception {
        UUID actorUserId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/groups")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(groupService);
    }

    @Test
    void getUserGroupsShouldReturnOkWithGroupsForJwtSubject() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        LocalDate startDate = LocalDate.now().plusDays(5);
        LocalDate endDate = LocalDate.now().plusDays(10);

        GroupResponse response = buildGroupResponse(groupId, actorUserId, startDate, endDate);
        when(groupService.getUserGroups(actorUserId)).thenReturn(List.of(response));

        mockMvc.perform(get("/api/v1/groups")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(groupId.toString()))
            .andExpect(jsonPath("$[0].name").value("Barcelona Tatili"));

        verify(groupService).getUserGroups(actorUserId);
    }

    @Test
    void getGroupDetailShouldReturnOkForAuthorizedMember() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        LocalDate startDate = LocalDate.now().plusDays(5);
        LocalDate endDate = LocalDate.now().plusDays(10);

        GroupResponse response = buildGroupResponse(groupId, actorUserId, startDate, endDate);
        when(groupService.getGroupDetail(actorUserId, groupId)).thenReturn(response);

        mockMvc.perform(get("/api/v1/groups/{groupId}", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(groupId.toString()))
            .andExpect(jsonPath("$.destinationName").value("Barcelona"));

        verify(groupService).getGroupDetail(actorUserId, groupId);
    }

    @Test
    void getGroupDetailShouldReturnForbiddenWhenServiceRejectsAccess() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        when(groupService.getGroupDetail(actorUserId, groupId))
            .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));

        mockMvc.perform(get("/api/v1/groups/{groupId}", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isForbidden());

        verify(groupService).getGroupDetail(actorUserId, groupId);
    }

    private GroupResponse buildGroupResponse(
        UUID groupId,
        UUID createdByUserId,
        LocalDate startDate,
        LocalDate endDate
    ) {
        return new GroupResponse(
            groupId,
            "Barcelona Tatili",
            "Yaz tatili planı",
            "Barcelona",
            41.3874,
            2.1686,
            null,
            null,
            null,
            startDate,
            endDate,
            LocalTime.of(9, 0),
            LocalTime.of(21, 0),
            "Europe/Madrid",
            Currency.EUR,
            8,
            0,
            GroupStatus.PLANNING,
            createdByUserId,
            OffsetDateTime.now(),
            List.of()
        );
    }
}