package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.service.GroupService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups")
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    @PostMapping
    public ResponseEntity<GroupResponse> createGroup(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody CreateGroupRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        GroupResponse response = groupService.createGroup(actorUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<GroupResponse>> getUserGroups(
        @AuthenticationPrincipal Jwt jwt
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(groupService.getUserGroups(actorUserId));
    }

    @GetMapping("/{groupId}")
    public ResponseEntity<GroupResponse> getGroupDetail(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(groupService.getGroupDetail(actorUserId, groupId));
    }
}