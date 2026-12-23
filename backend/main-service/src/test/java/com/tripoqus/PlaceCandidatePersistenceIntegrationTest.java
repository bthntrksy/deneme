package com.tripoqus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.PlaceRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.GroupService;
import com.tripoqus.service.PlaceCandidatePersistenceService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "tripoqus.route.jobs.enabled=false"
)
@Transactional
class PlaceCandidatePersistenceIntegrationTest {

    @PersistenceContext
    private EntityManager em;

    @Autowired
    private GroupService groupService;

    @Autowired
    private GroupRepository groupRepository;

    @Autowired
    private PlaceRepository placeRepository;

    @Autowired
    private TempRouteCandidateRepository candidateRepository;

    @Autowired
    private PlaceCandidatePersistenceService persistenceService;

    @Test
    void shouldSharePlaceButKeepGroupSpecificCandidates() {

        Group firstGroup = createGroup(Currency.TRY);
        Group secondGroup = createGroup(Currency.EUR);

        UUID firstGroupId = firstGroup.getId();
        UUID secondGroupId = secondGroup.getId();

        String osmId = "osm_test_" + UUID.randomUUID();

        var firstPlace = discoveredPlace(
                osmId,
                Currency.TRY,
                "300.00",
                ItineraryStopNodeType.ATTRACTION
        );

        var secondPlace = discoveredPlace(
                osmId,
                Currency.EUR,
                "15.00",
                ItineraryStopNodeType.ATTRACTION
        );

        var firstMap = persist(firstGroup, List.of(firstPlace));

        var secondMap = persist(secondGroup, List.of(secondPlace));

        UUID placeId = firstMap.get(osmId).getId();

        assertEquals(
                placeId,
                secondMap.get(osmId).getId()
        );

        em.flush();
        em.clear();

        var savedPlace = placeRepository
                .findByOsmId(osmId)
                .orElseThrow();

        assertEquals(Currency.TRY, savedPlace.getCurrency());

        assertEquals(
                30.72,
                savedPlace.getLocation().getX(),
                0.000001
        );

        assertEquals(
                36.90,
                savedPlace.getLocation().getY(),
                0.000001
        );

        assertEquals(
                4326,
                savedPlace.getLocation().getSRID()
        );

        var firstCandidate = candidateRepository
                .findByGroup_IdAndPlace_Id(
                        firstGroupId,
                        placeId
                )
                .orElseThrow();

        var secondCandidate = candidateRepository
                .findByGroup_IdAndPlace_Id(
                        secondGroupId,
                        placeId
                )
                .orElseThrow();

        assertNotEquals(
                firstCandidate.getId(),
                secondCandidate.getId()
        );

        assertEquals(
                new BigDecimal("300.00"),
                firstCandidate.getEstimatedCostPerPerson()
        );

        assertEquals(
                new BigDecimal("15.00"),
                secondCandidate.getEstimatedCostPerPerson()
        );

        assertEquals(
                75,
                firstCandidate.getRecommendedVisitDurationMin()
        );

        assertEquals(
                LocalTime.of(23, 59, 59),
                firstCandidate.getIdealTimeWindowEnd()
        );
    }

    @Test
    void shouldUpdateCandidatePoolWithoutDeletingPlaces() {

        Group group = createGroup(Currency.TRY);

        UUID groupId = group.getId();

        String firstOsmId =
                "osm_test_" + UUID.randomUUID();

        String secondOsmId =
                "osm_test_" + UUID.randomUUID();

        var firstPlace = discoveredPlace(
                firstOsmId,
                Currency.TRY,
                "100.00",
                ItineraryStopNodeType.ATTRACTION
        );

        var secondPlace = discoveredPlace(
                secondOsmId,
                Currency.TRY,
                "250.00",
                ItineraryStopNodeType.MANDATORY_RESTAURANT
        );

        var places = persist(
                group,
                List.of(firstPlace, secondPlace)
        );

        UUID firstPlaceId =
                places.get(firstOsmId).getId();

        UUID secondPlaceId =
                places.get(secondOsmId).getId();

        em.flush();
        em.clear();

        var firstCandidate = candidateRepository
                .findByGroup_IdAndPlace_Id(
                        groupId,
                        firstPlaceId
                )
                .orElseThrow();

        var secondCandidate = candidateRepository
                .findByGroup_IdAndPlace_Id(
                        groupId,
                        secondPlaceId
                )
                .orElseThrow();

        UUID originalCandidateId =
                firstCandidate.getId();

        assertTrue(firstCandidate.getIsSelectedInRoute());

        assertFalse(secondCandidate.getIsSelectedInRoute());

        assertEquals(
                ItineraryStopNodeType.MANDATORY_RESTAURANT,
                secondCandidate.getNodeType()
        );

        assertTrue(
                secondCandidate.getExclusionReason()
                        .startsWith("BUDGET_LIMIT")
        );

        Group lockedGroup = groupRepository
                .findActiveByIdForUpdate(groupId)
                .orElseThrow();

        var updatedPlace = discoveredPlace(
                firstOsmId,
                Currency.TRY,
                "150.00",
                ItineraryStopNodeType.ATTRACTION
        );

        persist(lockedGroup, List.of(updatedPlace));

        em.flush();
        em.clear();

        var updatedCandidate = candidateRepository
                .findByGroup_IdAndPlace_Id(
                        groupId,
                        firstPlaceId
                )
                .orElseThrow();

        assertEquals(
                originalCandidateId,
                updatedCandidate.getId()
        );

        assertEquals(
                new BigDecimal("150.00"),
                updatedCandidate.getEstimatedCostPerPerson()
        );

        assertTrue(
                candidateRepository
                        .findByGroup_IdAndPlace_Id(
                                groupId,
                                secondPlaceId
                        )
                        .isEmpty()
        );

        assertTrue(
                placeRepository.findById(secondPlaceId)
                        .isPresent()
        );
    }

    private java.util.Map<String, com.tripoqus.entity.Place>
            persist(
                    Group group,
                    List<DiscoveryResult.DiscoveredPlace> discovered) {

        var discovery = new DiscoveryResult(
                "Antalya",
                discovered,
                "llm_curated"
        );

        var nodes = discovered.stream()
                .map(place ->
                        new RoutePlanningRequest.PlaceNode(
                                place.placeId(),
                                place.name(),
                                place.lat(),
                                place.lng(),
                                place.nodeType(),
                                75,
                                place.openMinute(),
                                place.closeMinute(),
                                5,
                                place.hoursConfidence(),
                                place.estimatedCost()
                        )
                )
                .toList();

        var request = new RoutePlanningRequest(
                1,
                540,
                1200,
                "walking",
                new RoutePlanningRequest.Accommodation(
                        "Hotel",
                        36.8969,
                        30.7133
                ),
                nodes,
                List.of(),
                null
        );

        var selected = nodes.get(0);

        var stop = new RoutePlanningResult.ScheduledStop(
                1,
                selected.placeId(),
                selected.name(),
                selected.nodeType(),
                selected.lat(),
                selected.lng(),
                600,
                675,
                10,
                0.5,
                selected.openMinute(),
                selected.closeMinute(),
                false,
                false,
                selected.hoursConfidence(),
                selected.estimatedCost()
        );

        var day = new RoutePlanningResult.DayItinerary(
                1,
                0,
                10,
                0.5,
                RoutePlanningResult.DistanceSource.HAVERSINE,
                null,
                null,
                null,
                List.of(stop)
        );

        var exclusions = nodes.stream()
                .skip(1)
                .map(node ->
                        new RoutePlanningResult.ExcludedPlace(
                                node.placeId(),
                                1,
                                RoutePlanningResult.ExclusionCode
                                        .BUDGET_LIMIT,
                                "Budget limit reached"
                        )
                )
                .toList();

        var result = new RoutePlanningResult(
                List.of(day),
                0,
                exclusions.stream()
                        .map(RoutePlanningResult.ExcludedPlace::placeId)
                        .toList(),
                exclusions,
                List.of()
        );

        return persistenceService.persistCandidates(
                group,
                discovery,
                request,
                result
        );
    }

    private DiscoveryResult.DiscoveredPlace discoveredPlace(
            String osmId,
            Currency currency,
            String cost,
            ItineraryStopNodeType nodeType) {

        return new DiscoveryResult.DiscoveredPlace(
                osmId,
                "Test Place",
                nodeType == ItineraryStopNodeType.ATTRACTION
                        ? "museum" : "restaurant",
                nodeType,
                36.90,
                30.72,
                60,
                540,
                1440,
                null,
                HoursConfidence.AI_ESTIMATED,
                new BigDecimal(cost),
                currency,
                0.90,
                "Matches group preferences"
        );
    }

    private Group createGroup(Currency currency) {

        User user = new User();

        user.setEmail(
                "candidate-test-" + UUID.randomUUID()
                        + "@example.com"
        );

        user.setFullName("Candidate Persistence Test");
        user.setPasswordHash("hashed-password");

        em.persist(user);
        em.flush();

        LocalDate startDate =
                LocalDate.now().plusDays(10);

        UUID groupId = groupService.createGroup(
                user.getId(),
                new CreateGroupRequest(
                        "Candidate Test Group",
                        null,
                        "Antalya",
                        36.8969,
                        30.7133,
                        "Test Hotel",
                        36.8969,
                        30.7133,
                        startDate,
                        startDate.plusDays(1),
                        LocalTime.of(9, 0),
                        LocalTime.of(20, 0),
                        "Europe/Istanbul",
                        currency,
                        15
                )
        ).id();

        em.flush();

        return groupRepository
                .findActiveByIdForUpdate(groupId)
                .orElseThrow();
    }
}