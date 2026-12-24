package com.tripoqus.service.impl;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.dto.response.GroupResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.GroupStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.GroupService;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.temporal.ChronoUnit;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class GroupServiceImpl implements GroupService {

    private static final int SRID_WGS84 = 4326;
    private static final LocalTime DEFAULT_DAILY_START_TIME = LocalTime.of(9, 0, 0);
    private static final LocalTime DEFAULT_DAILY_END_TIME = LocalTime.of(21, 0, 0);
    private static final int DEFAULT_MAX_MEMBERS = 15;
    private static final long MAX_TRIP_DAYS = 14;
    private static final int MIN_MEMBERS = 2;
    private static final int MAX_MEMBERS = 15;

    private final GeometryFactory geometryFactory = new GeometryFactory(new PrecisionModel(), SRID_WGS84);

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final GroupAccessService groupAccessService;

    public GroupServiceImpl(
            GroupRepository groupRepository,
            GroupMemberRepository groupMemberRepository,
            UserRepository userRepository,
            GroupAccessService groupAccessService) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.groupAccessService = groupAccessService;
    }

    @Override
    @Transactional
    public GroupResponse createGroup(UUID actorUserId, CreateGroupRequest request) {
        validateCreateGroupRequest(actorUserId, request);

        User creator = userRepository.findActiveById(actorUserId, UserStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Active user not found"));

        LocalTime dailyStartTime = request.dailyStartTime() != null
                ? request.dailyStartTime()
                : DEFAULT_DAILY_START_TIME;
        LocalTime dailyEndTime = request.dailyEndTime() != null
                ? request.dailyEndTime()
                : DEFAULT_DAILY_END_TIME;
        int maxMembers = request.maxMembers() != null
                ? request.maxMembers()
                : DEFAULT_MAX_MEMBERS;

        Group group = new Group();
        group.setName(request.name().trim());
        group.setDescription(trimToNull(request.description()));
        group.setDestinationName(request.destinationName().trim());
        group.setDestinationCenter(createPoint(request.destinationLongitude(), request.destinationLatitude()));
        group.setAccommodationName(trimToNull(request.accommodationName()));

        if (request.accommodationLatitude() != null && request.accommodationLongitude() != null) {
            group.setAccommodationLocation(
                    createPoint(request.accommodationLongitude(), request.accommodationLatitude()));
        } else {
            group.setAccommodationLocation(null);
        }

        group.setStartDate(request.startDate());
        group.setEndDate(request.endDate());
        group.setDailyStartTime(dailyStartTime);
        group.setDailyEndTime(dailyEndTime);
        group.setTimezone(request.timezone().trim());
        group.setBaseCurrency(request.baseCurrency());
        group.setMaxMembers(maxMembers);
        group.setCurrentRouteVersion(0);
        group.setStatus(GroupStatus.PLANNING);
        group.setIsDeleted(false);
        group.setCreatedBy(creator);

        Group savedGroup = groupRepository.save(group);

        GroupMember adminMember = new GroupMember();
        adminMember.setGroup(savedGroup);
        adminMember.setUser(creator);
        adminMember.setRole(GroupMemberRole.GROUP_ADMIN);
        adminMember.setStatus(GroupMemberStatus.ACTIVE);

        GroupMember savedAdminMember = groupMemberRepository.save(adminMember);

        return toGroupResponse(savedGroup, List.of(savedAdminMember));
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupResponse> getUserGroups(UUID actorUserId) {
        if (actorUserId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID is required");
        }

        List<GroupMember> userMemberships = groupMemberRepository.findAllByUserIdAndStatusWithGroup(
                actorUserId,
                GroupMemberStatus.ACTIVE);

        if (userMemberships.isEmpty()) {
            return List.of();
        }

        List<UUID> groupIds = userMemberships.stream()
                .map(membership -> membership.getGroup().getId())
                .toList();

        Map<UUID, List<GroupMember>> activeMembersByGroupId = groupMemberRepository
                .findAllByGroupIdInAndStatusWithUser(groupIds, GroupMemberStatus.ACTIVE)
                .stream()
                .collect(Collectors.groupingBy(member -> member.getGroup().getId()));

        return userMemberships.stream()
                .map(GroupMember::getGroup)
                .map(group -> toGroupResponse(group, activeMembersByGroupId.getOrDefault(group.getId(), List.of())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public GroupResponse getGroupDetail(UUID actorUserId, UUID groupId) {
        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = groupRepository.findActiveById(groupId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
                groupId,
                GroupMemberStatus.ACTIVE);

        return toGroupResponse(group, activeMembers);
    }

    private void validateCreateGroupRequest(UUID actorUserId, CreateGroupRequest request) {
        if (actorUserId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID is required");
        }
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Create group request is required");
        }
        if (request.name() == null || request.name().isBlank() || request.name().trim().length() > 150) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group name is invalid");
        }
        if (request.destinationName() == null || request.destinationName().isBlank()
                || request.destinationName().trim().length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Destination name is invalid");
        }
        if (request.accommodationName() != null && request.accommodationName().trim().length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Accommodation name is invalid");
        }

        validateCoordinatePair(request.destinationLatitude(), request.destinationLongitude(), "Destination");

        boolean hasAccLat = request.accommodationLatitude() != null;
        boolean hasAccLon = request.accommodationLongitude() != null;
        if (hasAccLat != hasAccLon) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Accommodation latitude and longitude must be provided together");
        }
        if (hasAccLat) {
            validateCoordinatePair(request.accommodationLatitude(), request.accommodationLongitude(), "Accommodation");
        }

        if (request.startDate() == null || request.endDate() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Start date and end date are required");
        }
        if (request.endDate().isBefore(request.startDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "End date cannot be before start date");
        }
        
        long tripDays = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        if (tripDays > MAX_TRIP_DAYS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Trip duration must be at most " + MAX_TRIP_DAYS + " days");
        }

        LocalTime dailyStartTime = request.dailyStartTime() != null
                ? request.dailyStartTime()
                : DEFAULT_DAILY_START_TIME;
        LocalTime dailyEndTime = request.dailyEndTime() != null
                ? request.dailyEndTime()
                : DEFAULT_DAILY_END_TIME;
        if (!dailyEndTime.isAfter(dailyStartTime)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Daily end time must be after daily start time");
        }

        if (request.timezone() == null || request.timezone().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Timezone is required");
        }
        String normalizedTimezone = request.timezone().trim();
        if (!ZoneId.getAvailableZoneIds().contains(normalizedTimezone)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid IANA timezone: " + normalizedTimezone);
        }

        if (request.baseCurrency() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Base currency is required");
        }

        int maxMembers = request.maxMembers() != null ? request.maxMembers() : DEFAULT_MAX_MEMBERS;
        if (maxMembers < MIN_MEMBERS || maxMembers > MAX_MEMBERS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Max members must be between " + MIN_MEMBERS + " and " + MAX_MEMBERS);
        }
    }

    private void validateCoordinatePair(Double latitude, Double longitude, String label) {
        if (latitude == null || longitude == null || !Double.isFinite(latitude) || !Double.isFinite(longitude)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " coordinates are required");
        }
        if (latitude < -90.0 || latitude > 90.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " latitude must be between -90 and 90");
        }
        if (longitude < -180.0 || longitude > 180.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    label + " longitude must be between -180 and 180");
        }
    }

    private Point createPoint(double longitude, double latitude) {
        return geometryFactory.createPoint(new Coordinate(longitude, latitude));
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private GroupResponse toGroupResponse(Group group, List<GroupMember> members) {
        Point destinationCenter = group.getDestinationCenter();
        Point effectiveAccommodation = group.getAccommodationLocation() != null
                ? group.getAccommodationLocation()
                : destinationCenter;

        List<GroupMemberResponse> memberResponses = members.stream()
                .map(this::toGroupMemberResponse)
                .toList();

        return new GroupResponse(
                group.getId(),
                group.getName(),
                group.getDescription(),
                group.getDestinationName(),
                destinationCenter != null ? destinationCenter.getY() : null,
                destinationCenter != null ? destinationCenter.getX() : null,
                group.getAccommodationName(),
                effectiveAccommodation != null ? effectiveAccommodation.getY() : null,
                effectiveAccommodation != null ? effectiveAccommodation.getX() : null,
                group.getStartDate(),
                group.getEndDate(),
                group.getDailyStartTime(),
                group.getDailyEndTime(),
                group.getTimezone(),
                group.getBaseCurrency(),
                group.getMaxMembers(),
                group.getCurrentRouteVersion(),
                group.getStatus(),
                group.getCreatedBy() != null ? group.getCreatedBy().getId() : null,
                group.getCreatedAt(),
                memberResponses);
    }

    private GroupMemberResponse toGroupMemberResponse(GroupMember member) {
        User user = member.getUser();
        return new GroupMemberResponse(
                member.getId(),
                user.getId(),
                user.getFullName(),
                user.getAvatarUrl(),
                member.getRole(),
                member.getStatus(),
                member.getJoinedAt());
    }
}