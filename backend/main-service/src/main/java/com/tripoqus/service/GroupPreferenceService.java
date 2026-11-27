package com.tripoqus.service;

import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;

import java.util.UUID;

public interface GroupPreferenceService {

    void updatePreferences(UUID actorUserId, UUID groupId, UpdatePreferencesRequest request);

    GroupPreferenceSummaryResponse getGroupPreferenceSummary(UUID actorUserId, UUID groupId);
}