package com.tripoqus.service.impl;

import com.tripoqus.dto.request.UpdatePreferencesRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.UserPreferenceTag;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.UserPreferenceTagRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.GroupPreferenceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class GroupPreferenceServiceImpl implements GroupPreferenceService {

    private static final BigDecimal DEFAULT_TAG_WEIGHT = new BigDecimal("1.00");
    private static final BigDecimal MIN_TAG_WEIGHT = new BigDecimal("0.10");
    private static final BigDecimal MAX_TAG_WEIGHT = new BigDecimal("5.00");
    private static final int MAX_TAG_NAME_LENGTH = 64;

    private static final List<PreferredPace> PACE_TIE_BREAK_ORDER = List.of(
        PreferredPace.MODERATE,
        PreferredPace.RELAXED,
        PreferredPace.FAST_PACED
    );

    private static final List<TransportMode> TRANSPORT_TIE_BREAK_ORDER = List.of(
        TransportMode.WALKING,
        TransportMode.DRIVING
    );

    private final GroupMemberRepository groupMemberRepository;
    private final UserPreferenceTagRepository userPreferenceTagRepository;
    private final GroupAccessService groupAccessService;

    public GroupPreferenceServiceImpl(
        GroupMemberRepository groupMemberRepository,
        UserPreferenceTagRepository userPreferenceTagRepository,
        GroupAccessService groupAccessService
    ) {
        this.groupMemberRepository = groupMemberRepository;
        this.userPreferenceTagRepository = userPreferenceTagRepository;
        this.groupAccessService = groupAccessService;
    }

    @Override
    @Transactional
    public void updatePreferences(UUID actorUserId, UUID groupId, UpdatePreferencesRequest request) {
        validateUpdateRequest(actorUserId, groupId, request);

        groupAccessService.requireActiveMember(groupId, actorUserId);

        GroupMember member = groupMemberRepository.findByGroupIdAndUserIdForUpdate(groupId, actorUserId)
            .filter(gm -> gm.getStatus() == GroupMemberStatus.ACTIVE)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Active group membership not found"));

        member.setMaxBudget(request.maxBudget());
        member.setPreferredPace(request.preferredPace());
        member.setPreferredTransport(request.preferredTransport());
        groupMemberRepository.save(member);

        userPreferenceTagRepository.deleteAllByGroupMemberId(member.getId());

        if (request.tags() != null && !request.tags().isEmpty()) {
            List<UserPreferenceTag> newTags = new ArrayList<>();
            for (UpdatePreferencesRequest.TagPreference tagPref : request.tags()) {
                UserPreferenceTag tag = new UserPreferenceTag();
                tag.setGroupMember(member);
                tag.setTagName(normalizeTagName(tagPref.tagName()));
                tag.setWeight(tagPref.weight() != null ? tagPref.weight() : DEFAULT_TAG_WEIGHT);
                newTags.add(tag);
            }
            userPreferenceTagRepository.saveAll(newTags);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public GroupPreferenceSummaryResponse getGroupPreferenceSummary(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
            groupId,
            GroupMemberStatus.ACTIVE
        );

        if (activeMembers.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No active members found in group");
        }

        List<BigDecimal> budgets = activeMembers.stream()
            .map(GroupMember::getMaxBudget)
            .filter(budget -> budget != null)
            .toList();

        BigDecimal minBudget = null;
        BigDecimal maxBudget = null;
        BigDecimal averageBudget = null;

        if (!budgets.isEmpty()) {
            minBudget = budgets.stream().min(BigDecimal::compareTo).orElse(null);
            maxBudget = budgets.stream().max(BigDecimal::compareTo).orElse(null);
            BigDecimal sum = budgets.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            averageBudget = sum.divide(BigDecimal.valueOf(budgets.size()), 2, RoundingMode.HALF_UP);
        }

        List<UUID> memberIds = activeMembers.stream()
            .map(GroupMember::getId)
            .toList();

        List<UserPreferenceTag> allTags = userPreferenceTagRepository.findAllByGroupMemberIdIn(memberIds);
        Map<String, BigDecimal> interestScores = calculateInterestScores(allTags, activeMembers.size());

        PreferredPace groupPace = resolvePreferredPace(activeMembers);
        TransportMode groupTransport = resolvePreferredTransport(activeMembers);

        return new GroupPreferenceSummaryResponse(
            groupId,
            activeMembers.size(),
            minBudget,
            maxBudget,
            averageBudget,
            interestScores,
            groupPace,
            groupTransport
        );
    }

    private void validateUpdateRequest(UUID actorUserId, UUID groupId, UpdatePreferencesRequest request) {
        if (actorUserId == null || groupId == null || request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID, group ID and request are required");
        }
        if (request.maxBudget() != null && request.maxBudget().compareTo(BigDecimal.ZERO) < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Max budget cannot be negative");
        }
        if (request.preferredPace() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Preferred pace is required");
        }
        if (request.preferredTransport() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Preferred transport is required");
        }
        if (request.preferredTransport() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Preferred transport is required");
        }
        if (request.preferredTransport() != TransportMode.WALKING
            && request.preferredTransport() != TransportMode.DRIVING) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Only WALKING and DRIVING transport modes are supported in MVP"
            );
        }

        if (request.tags() != null) {
            Set<String> seenTags = new HashSet<>();
            for (UpdatePreferencesRequest.TagPreference tagPref : request.tags()) {
                if (tagPref == null || tagPref.tagName() == null || tagPref.tagName().isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tag name is required");
                }
                String normalized = normalizeTagName(tagPref.tagName());
                if (normalized.length() > MAX_TAG_NAME_LENGTH) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tag name must be at most 64 characters");
                }
                if (!seenTags.add(normalized)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate tag name: " + normalized);
                }
                if (tagPref.weight() != null) {
                    if (tagPref.weight().compareTo(MIN_TAG_WEIGHT) < 0 || tagPref.weight().compareTo(MAX_TAG_WEIGHT) > 0) {
                        throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Tag weight must be between 0.10 and 5.00"
                        );
                    }
                }
            }
        }
    }

    private String normalizeTagName(String rawTagName) {
        return rawTagName.trim().toLowerCase(Locale.ROOT);
    }

    private Map<String, BigDecimal> calculateInterestScores(List<UserPreferenceTag> allTags, int activeMemberCount) {
        if (allTags.isEmpty()) {
            return Map.of();
        }

        Map<String, BigDecimal> totalWeights = new HashMap<>();
        for (UserPreferenceTag tag : allTags) {
            String name = normalizeTagName(tag.getTagName());
            totalWeights.merge(name, tag.getWeight(), BigDecimal::add);
        }

        BigDecimal divisor = BigDecimal.valueOf(activeMemberCount);
        return totalWeights.entrySet().stream()
            .map(entry -> Map.entry(
                entry.getKey(),
                entry.getValue().divide(divisor, 2, RoundingMode.HALF_UP)
            ))
            .sorted(
                Map.Entry.<String, BigDecimal>comparingByValue(Comparator.reverseOrder())
                    .thenComparing(Map.Entry.comparingByKey())
            )
            .collect(
                LinkedHashMap::new,
                (map, entry) -> map.put(entry.getKey(), entry.getValue()),
                LinkedHashMap::putAll
            );
    }

    private PreferredPace resolvePreferredPace(List<GroupMember> activeMembers) {
        Map<PreferredPace, Integer> counts = new EnumMap<>(PreferredPace.class);
        for (GroupMember member : activeMembers) {
            PreferredPace pace = member.getPreferredPace() != null ? member.getPreferredPace() : PreferredPace.MODERATE;
            counts.merge(pace, 1, Integer::sum);
        }

        return PACE_TIE_BREAK_ORDER.stream()
            .max(Comparator.comparingInt(pace -> counts.getOrDefault(pace, 0)))
            .orElse(PreferredPace.MODERATE);
    }

    private TransportMode resolvePreferredTransport(List<GroupMember> activeMembers) {
        Map<TransportMode, Integer> counts = new EnumMap<>(TransportMode.class);
        for (GroupMember member : activeMembers) {
            TransportMode transport = member.getPreferredTransport() != null
                ? member.getPreferredTransport()
                : TransportMode.WALKING;
            counts.merge(transport, 1, Integer::sum);
        }

        return TRANSPORT_TIE_BREAK_ORDER.stream()
            .max(Comparator.comparingInt(transport -> counts.getOrDefault(transport, 0)))
            .orElse(TransportMode.WALKING);
    }
}