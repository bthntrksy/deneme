package com.tripoqus.controller;

import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.service.GroupPreferenceService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups/{groupId}/preferences")
public class GroupPreferenceController {

    private final GroupPreferenceService groupPreferenceService;

    public GroupPreferenceController(GroupPreferenceService groupPreferenceService) {
        this.groupPreferenceService = groupPreferenceService;
    }

    @PutMapping
    public ResponseEntity<Void> updatePreferences(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @Valid @RequestBody UpdatePreferencesRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        groupPreferenceService.updatePreferences(actorUserId, groupId, request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/summary")
    public ResponseEntity<GroupPreferenceSummaryResponse> getGroupPreferenceSummary(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(groupPreferenceService.getGroupPreferenceSummary(actorUserId, groupId));
    }
}