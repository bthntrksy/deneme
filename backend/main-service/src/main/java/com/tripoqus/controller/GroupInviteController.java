package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.service.GroupInviteService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups")
public class GroupInviteController {

    private final GroupInviteService groupInviteService;

    public GroupInviteController(GroupInviteService groupInviteService) {
        this.groupInviteService = groupInviteService;
    }

    @PostMapping("/{groupId}/invites")
    public ResponseEntity<GroupInviteResponse> createInvite(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @Valid @RequestBody(required = false) CreateInviteRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        GroupInviteResponse response = groupInviteService.createInvite(actorUserId, groupId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{groupId}/invites/{inviteCode}")
    public ResponseEntity<Void> revokeInvite(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable String inviteCode
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        groupInviteService.revokeInvite(actorUserId, groupId, inviteCode);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/join")
    public ResponseEntity<GroupMemberResponse> joinGroup(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody JoinGroupRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        GroupMemberResponse response = groupInviteService.joinGroup(actorUserId, request);
        return ResponseEntity.ok(response);
    }
}