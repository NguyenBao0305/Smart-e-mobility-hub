package com.room209.semh.api.controller;

import com.room209.semh.common.enums.HubOperationalStatus;
import com.room209.semh.common.enums.OwnershipType;
import com.room209.semh.common.enums.UserRole;
import com.room209.semh.common.enums.VehicleStatus;
import com.room209.semh.domain.entity.Vehicle;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.domain.repository.VehicleRepository;
import com.room209.semh.domain.repository.HubRepository;
import com.room209.semh.domain.repository.ParkingSpaceRepository;
import com.room209.semh.domain.repository.UserRepository;
import com.room209.semh.domain.repository.ChargingPointRepository;
import com.room209.semh.domain.repository.ReservationRepository;
import com.room209.semh.domain.repository.VehicleTypeRepository;
import com.room209.semh.common.enums.ChargingPointStatus;
import com.room209.semh.common.enums.ResourceReadiness;
import com.room209.semh.common.enums.ParkingSpaceStatus;
import com.room209.semh.common.enums.ReservationStatus;
import com.room209.semh.common.enums.ReservationType;
import com.room209.semh.service.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.security.core.Authentication;

@RestController
@RequestMapping("/api/v1/catalog")
public class CatalogController {
    private final VehicleRepository vehicles;
    private final ResourceEligibilityPolicy eligibility;
    private final HubRepository hubs;
    private final ParkingSpaceRepository spaces;
    private final UserRepository users;
    private final ChargingPointRepository points;
    private final ReservationRepository reservations;
    private final AuditService audit;
    private final VehicleTypeRepository types;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${semh.freshness:PT10M}")
    private java.time.Duration freshness;

    public CatalogController(VehicleRepository vehicles, ResourceEligibilityPolicy eligibility, HubRepository hubs,
                             ParkingSpaceRepository spaces, UserRepository users, ChargingPointRepository points,
                             ReservationRepository reservations, AuditService audit, VehicleTypeRepository types,
                             Clock clock) {
        this.vehicles = vehicles;
        this.eligibility = eligibility;
        this.hubs = hubs;
        this.spaces = spaces;
        this.users = users;
        this.points = points;
        this.reservations = reservations;
        this.audit = audit;
        this.types = types;
        this.clock = clock;
    }

    public record VehicleView(Long id, String code, String licensePlate, String vehicleType, Long hubId, String hubName,
        Integer batteryLevel, String status, boolean isPickupEligible, String eligibilityReason,
        OffsetDateTime observedAt, Long resourceVersion, Long allocationVersion) {}
    public record TypeOption(Long id, String code, String name, BigDecimal batteryCapacityKwh, String supportedConnector, BigDecimal maxChargingPowerKw) {}
    public record RegisterPrivateVehicleRequest(
        @NotBlank @Size(max = 30) String code,
        @NotBlank @Size(max = 30) String licensePlate,
        @NotNull Long vehicleTypeId,
        @Min(0) @Max(100) Integer initialBatteryLevel) {}
    public record SearchPage(List<VehicleView> items, int page, int size, long totalElements, int totalPages) {}
    public record HubView(Long id, String code, String name, String location, Double latitude, Double longitude) {}
    public record SpaceView(Long id, String code, Long resourceVersion, Long allocationVersion) {}
    public record ChargingPointView(Long id, String code, String connectorType, java.math.BigDecimal maxPowerKw, OffsetDateTime observedAt) {}
    public record Availability(HubView hub, OffsetDateTime snapshotAt, List<SpaceView> availableParkingSpaces, List<ChargingPointView> availableChargingPoints) {}

    public record JourneyHubInfo(Long id, String code, String name, String location, Double latitude, Double longitude,
                                 Double distanceMeters, int availableVehicles, int availableParkingSpaces) {}

    public record JourneyRecommendation(
        String status,
        String message,
        JourneyHubInfo originHub,
        JourneyHubInfo destinationHub,
        VehicleView recommendedVehicle,
        Double tripDistanceKm,
        Integer estimatedMinutes,
        List<JourneyHubInfo> alternativeOriginHubs,
        List<JourneyHubInfo> alternativeDestinationHubs
    ) {}

    public static double calculateDistanceKm(double lat1, double lon1, double lat2, double lon2) {
        final int R = 6371;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return R * c;
    }

    @GetMapping("/hubs")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public List<HubView> hubs() {
        return hubs.findAll().stream()
                .filter(h -> h.getOperationalStatus() == HubOperationalStatus.ACTIVE)
                .map(h -> new HubView(h.getId(), h.getCode(), h.getName(), h.getLocation(), h.getLatitude(), h.getLongitude()))
                .toList();
    }

    @GetMapping("/vehicle-types")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public List<TypeOption> vehicleTypes() {
        return types.findAll().stream()
                .filter(t -> "E_BIKE".equalsIgnoreCase(t.getCode()) || "E_SCOOTER".equalsIgnoreCase(t.getCode()))
                .map(type -> new TypeOption(
                        type.getId(),
                        type.getCode(),
                        type.getName(),
                        type.getBatteryCapacityKwh(),
                        type.getSupportedConnector().name(),
                        type.getMaxChargingPowerKw()))
                .toList();
    }

    @GetMapping("/my-vehicles")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public List<VehicleView> myVehicles(Authentication auth) {
        if (auth == null) return List.of();
        var user = users.findByEmailIgnoreCase(auth.getName()).orElse(null);
        if (user == null) return List.of();
        return vehicles.findAll().stream()
                .filter(v -> v.getOwnerUser() != null && v.getOwnerUser().getId().equals(user.getId()))
                .map(this::view)
                .toList();
    }

    @PostMapping("/my-vehicles")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('PrivateEVOwner')")
    @Transactional
    public VehicleView registerPrivateVehicle(
            Authentication auth,
            @Valid @RequestBody RegisterPrivateVehicleRequest req) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        var user = users.findByEmailIgnoreCase(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        if (user.getRole() != UserRole.PrivateEVOwner) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Chỉ chủ xe cá nhân mới được đăng ký phương tiện.");
        }

        String code = req.code().strip().toUpperCase(Locale.ROOT);
        String plate = req.licensePlate().strip().toUpperCase(Locale.ROOT);

        if (vehicles.existsByCodeIgnoreCase(code)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Mã xe đã tồn tại trong hệ thống.");
        }
        if (vehicles.existsByLicensePlateIgnoreCase(plate)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Biển số xe đã được đăng ký.");
        }

        var type = types.findById(req.vehicleTypeId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Không tìm thấy loại phương tiện."));

        if (!"E_BIKE".equalsIgnoreCase(type.getCode())
                && !"E_SCOOTER".equalsIgnoreCase(type.getCode())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Hub chỉ hỗ trợ xe đạp điện và xe máy điện.");
        }

        var vehicle = new Vehicle();
        vehicle.setCode(code);
        vehicle.setLicensePlate(plate);
        vehicle.setVehicleType(type);
        vehicle.setOwnershipType(OwnershipType.PRIVATE);
        vehicle.setOwnerUser(user);
        vehicle.setStatus(VehicleStatus.Available);
        vehicle.setReadiness(ResourceReadiness.VERIFIED);
        vehicle.setStatusReason("VERIFIED");
        vehicle.setBatteryLevel(
                req.initialBatteryLevel() != null ? req.initialBatteryLevel() : 100);
        vehicle.setNeedsCharging(false);
        vehicle.setCableConnected(false);
        vehicle.setCurrentHub(null);
        vehicle.setCurrentParkingSpace(null);
        vehicle.setLastTelemetryAt(OffsetDateTime.now(clock));

        var saved = vehicles.saveAndFlush(vehicle);
        var result = view(saved);

        audit.recordAudit(
                user,
                "UC27",
                "REGISTER_PRIVATE_VEHICLE",
                "Vehicle",
                String.valueOf(saved.getId()),
                null,
                null,
                result);

        return result;
    }

    @GetMapping("/hubs/{id}/availability")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public Availability availability(@PathVariable Long id, Authentication auth) {
        var h = hubs.findById(id).filter(x -> x.getOperationalStatus() == HubOperationalStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        Long myHoldSpaceId = null;
        if (auth != null) {
            var currentUser = users.findByEmailIgnoreCase(auth.getName()).orElse(null);
            if (currentUser != null) {
                myHoldSpaceId = reservations.findByUserIdOrderByCreatedAtDesc(currentUser.getId()).stream()
                    .filter(r -> r.getReservationType() == ReservationType.PARKING_IMMEDIATE 
                              && r.getStatus() == ReservationStatus.Confirmed 
                              && r.getParkingSpace() != null
                              && r.getHub().getId().equals(id))
                    .map(r -> r.getParkingSpace().getId())
                    .findFirst().orElse(null);
            }
        }
        final Long myHoldId = myHoldSpaceId;

        var available = spaces.findByHubIdOrderByCodeAsc(id).stream()
                .filter(p -> (p.getStatus() == ParkingSpaceStatus.Available || (myHoldId != null && p.getId().equals(myHoldId)))
                          && p.getReadiness() == ResourceReadiness.VERIFIED)
                .map(p -> new SpaceView(p.getId(), p.getId().equals(myHoldId) ? p.getCode() + " ⭐ (Ô bạn đã giữ)" : p.getCode(), p.getResourceVersion(), p.getAllocationVersion()))
                .toList();

        var charging = points.findByHubIdOrderByCodeAsc(id).stream()
                .filter(p -> p.getStatus() == ChargingPointStatus.Available && p.getReadiness() == ResourceReadiness.VERIFIED && !p.isCableConnected() && p.getConnectedVehicle() == null && p.getHeldSessionId() == null)
                .map(p -> new ChargingPointView(p.getId(), p.getCode(), p.getConnectorType().name(), p.getMaxPowerKw(), p.getLastTelemetryAt()))
                .toList();

        return new Availability(new HubView(h.getId(), h.getCode(), h.getName(), h.getLocation(), h.getLatitude(), h.getLongitude()), OffsetDateTime.now(clock), available, charging);
    }

    private static String unaccent(String text) {
        if (text == null) return "";
        String normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD);
        String withoutDiacritics = normalized.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return withoutDiacritics.replace('đ', 'd').replace('Đ', 'D');
    }

    @GetMapping("/search")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public SearchPage search(@RequestParam(required = false) Long hubId,
                             @RequestParam(required = false) String vehicleType,
                             @RequestParam(required = false) String keyword,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "10") int size) {
        if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phân trang không hợp lệ");
        var activeHubs = hubs.findAll().stream().filter(h -> h.getOperationalStatus() == HubOperationalStatus.ACTIVE).map(com.room209.semh.domain.entity.Hub::getId).toList();
        var all = vehicles.findAll(PageRequest.of(0, 1000)).getContent().stream()
                .filter(v -> v.getOwnershipType() == com.room209.semh.common.enums.OwnershipType.SHARED)
                .filter(v -> v.getCurrentHub() != null && activeHubs.contains(v.getCurrentHub().getId()))
                .filter(v -> v.getStatus() == VehicleStatus.Available)
                .filter(v -> eligibility.evaluateVehicleForReserveOrPickup(v).eligible() && fresh(v) && v.getActiveHoldId() == null)
                .filter(v -> hubId == null || v.getCurrentHub().getId().equals(hubId))
                .filter(v -> {
                    if (vehicleType == null || vehicleType.isBlank()) return true;
                    String target = vehicleType.strip();
                    var vt = v.getVehicleType();
                    if (vt == null) return false;
                    String code = vt.getCode() != null ? vt.getCode() : "";
                    String name = vt.getName() != null ? vt.getName() : "";
                    if (code.equalsIgnoreCase(target) || name.equalsIgnoreCase(target)) return true;
                    if (target.equalsIgnoreCase("E_BIKE") && (name.toLowerCase().contains("đạp") || code.equalsIgnoreCase("E_BIKE"))) return true;
                    if (target.equalsIgnoreCase("E_SCOOTER") && (name.toLowerCase().contains("máy") || code.equalsIgnoreCase("E_SCOOTER"))) return true;
                    return unaccent(name.toLowerCase()).contains(unaccent(target.toLowerCase()));
                })
                .filter(v -> {
                    if (keyword == null || keyword.isBlank()) return true;
                    String normKeyword = unaccent(keyword.strip().toLowerCase());
                    String normCode = unaccent(v.getCode().toLowerCase());
                    String normHubName = unaccent(v.getCurrentHub().getName().toLowerCase());
                    String normHubCode = unaccent(v.getCurrentHub().getCode().toLowerCase());
                    return normCode.contains(normKeyword) || normHubName.contains(normKeyword) || normHubCode.contains(normKeyword);
                })
                .map(this::view).toList();
        int from = Math.min(page * size, all.size());
        int to = Math.min(from + size, all.size());
        var slice = all.subList(from, to);
        int totalPages = (all.size() + size - 1) / size;
        return new SearchPage(slice, page, size, all.size(), totalPages);
    }

    @GetMapping("/journey-plan")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public JourneyRecommendation planJourney(
            @RequestParam(required = false) Double originLat,
            @RequestParam(required = false) Double originLng,
            @RequestParam(required = false) Long originHubId,
            @RequestParam(required = false) Double destLat,
            @RequestParam(required = false) Double destLng,
            @RequestParam(required = false) Long destHubId,
            @RequestParam(required = false) String vehicleType) {

        var activeHubs = hubs.findAll().stream()
                .filter(h -> h.getOperationalStatus() == HubOperationalStatus.ACTIVE)
                .toList();

        if (activeHubs.isEmpty()) {
            return new JourneyRecommendation("NO_ACTIVE_HUBS", "Không có trạm Hub nào đang hoạt động.", null, null, null, 0.0, 0, List.of(), List.of());
        }

        // 1. Xác định Hub xuất phát (Origin Hub)
        com.room209.semh.domain.entity.Hub selectedOriginHub = null;
        if (originHubId != null) {
            selectedOriginHub = activeHubs.stream().filter(h -> h.getId().equals(originHubId)).findFirst().orElse(null);
        } else if (originLat != null && originLng != null) {
            final double oLat = originLat, oLng = originLng;
            selectedOriginHub = activeHubs.stream()
                    .filter(h -> h.getLatitude() != null && h.getLongitude() != null)
                    .min(java.util.Comparator.comparingDouble(h -> calculateDistanceKm(oLat, oLng, h.getLatitude(), h.getLongitude())))
                    .orElse(activeHubs.get(0));
        }
        if (selectedOriginHub == null) {
            selectedOriginHub = activeHubs.get(0);
        }

        // 2. Xác định Hub đích (Destination Hub)
        com.room209.semh.domain.entity.Hub selectedDestHub = null;
        if (destHubId != null) {
            selectedDestHub = activeHubs.stream().filter(h -> h.getId().equals(destHubId)).findFirst().orElse(null);
        } else if (destLat != null && destLng != null) {
            final double dLat = destLat, dLng = destLng;
            selectedDestHub = activeHubs.stream()
                    .filter(h -> h.getLatitude() != null && h.getLongitude() != null)
                    .min(java.util.Comparator.comparingDouble(h -> calculateDistanceKm(dLat, dLng, h.getLatitude(), h.getLongitude())))
                    .orElse(activeHubs.size() > 1 ? activeHubs.get(1) : activeHubs.get(0));
        }
        if (selectedDestHub == null) {
            final Long origId = selectedOriginHub.getId();
            selectedDestHub = activeHubs.stream().filter(h -> !h.getId().equals(origId)).findFirst().orElse(selectedOriginHub);
        }

        // Helper đếm xe khả dụng tại một Hub
        java.util.function.Function<com.room209.semh.domain.entity.Hub, List<VehicleView>> getAvailableVehiclesAtHub = (hub) -> {
            return vehicles.findAll().stream()
                    .filter(v -> v.getOwnershipType() == com.room209.semh.common.enums.OwnershipType.SHARED)
                    .filter(v -> v.getCurrentHub() != null && v.getCurrentHub().getId().equals(hub.getId()))
                    .filter(v -> v.getStatus() == VehicleStatus.Available)
                    .filter(v -> {
                    if (vehicleType == null || vehicleType.isBlank()) return true;
                    String target = vehicleType.strip();
                    var vt = v.getVehicleType();
                    if (vt == null) return false;
                    String code = vt.getCode() != null ? vt.getCode() : "";
                    String name = vt.getName() != null ? vt.getName() : "";
                    if (code.equalsIgnoreCase(target) || name.equalsIgnoreCase(target)) return true;
                    if (target.equalsIgnoreCase("E_BIKE") && (name.toLowerCase().contains("đạp") || code.equalsIgnoreCase("E_BIKE"))) return true;
                    if (target.equalsIgnoreCase("E_SCOOTER") && (name.toLowerCase().contains("máy") || code.equalsIgnoreCase("E_SCOOTER"))) return true;
                    return unaccent(name.toLowerCase()).contains(unaccent(target.toLowerCase()));
                })
                    .map(this::view)
                    .filter(VehicleView::isPickupEligible)
                    .sorted((v1, v2) -> Integer.compare(v2.batteryLevel() != null ? v2.batteryLevel() : 0, v1.batteryLevel() != null ? v1.batteryLevel() : 0))
                    .toList();
        };

        // Helper đếm chỗ đỗ khả dụng tại một Hub
        java.util.function.Function<com.room209.semh.domain.entity.Hub, Integer> getAvailableParkingSpacesAtHub = (hub) -> {
            return (int) spaces.findByHubIdOrderByCodeAsc(hub.getId()).stream()
                    .filter(p -> p.getStatus() == ParkingSpaceStatus.Available && p.getReadiness() == ResourceReadiness.VERIFIED)
                    .count();
        };

        var originVehicles = getAvailableVehiclesAtHub.apply(selectedOriginHub);
        int destParkingSpaces = getAvailableParkingSpacesAtHub.apply(selectedDestHub);

        // Tính khoảng cách giữa 2 Hub
        double tripDistanceKm = 0.0;
        if (selectedOriginHub.getLatitude() != null && selectedOriginHub.getLongitude() != null &&
            selectedDestHub.getLatitude() != null && selectedDestHub.getLongitude() != null) {
            tripDistanceKm = Math.round(calculateDistanceKm(selectedOriginHub.getLatitude(), selectedOriginHub.getLongitude(),
                    selectedDestHub.getLatitude(), selectedDestHub.getLongitude()) * 100.0) / 100.0;
        }

        int estimatedMinutes = (int) Math.max(3, Math.ceil((tripDistanceKm / 18.0) * 60) + 2);

        Double originDistanceMeters = null;
        if (originLat != null && originLng != null && selectedOriginHub.getLatitude() != null && selectedOriginHub.getLongitude() != null) {
            originDistanceMeters = (double) Math.round(calculateDistanceKm(originLat, originLng, selectedOriginHub.getLatitude(), selectedOriginHub.getLongitude()) * 1000);
        }

        Double destDistanceMeters = null;
        if (destLat != null && destLng != null && selectedDestHub.getLatitude() != null && selectedDestHub.getLongitude() != null) {
            destDistanceMeters = (double) Math.round(calculateDistanceKm(destLat, destLng, selectedDestHub.getLatitude(), selectedDestHub.getLongitude()) * 1000);
        }

        JourneyHubInfo originInfo = new JourneyHubInfo(selectedOriginHub.getId(), selectedOriginHub.getCode(), selectedOriginHub.getName(),
                selectedOriginHub.getLocation(), selectedOriginHub.getLatitude(), selectedOriginHub.getLongitude(),
                originDistanceMeters, originVehicles.size(), getAvailableParkingSpacesAtHub.apply(selectedOriginHub));

        JourneyHubInfo destInfo = new JourneyHubInfo(selectedDestHub.getId(), selectedDestHub.getCode(), selectedDestHub.getName(),
                selectedDestHub.getLocation(), selectedDestHub.getLatitude(), selectedDestHub.getLongitude(),
                destDistanceMeters, getAvailableVehiclesAtHub.apply(selectedDestHub).size(), destParkingSpaces);

        List<JourneyHubInfo> altOrigins = List.of();
        if (originVehicles.isEmpty()) {
            final Long currentOrigId = selectedOriginHub.getId();
            altOrigins = activeHubs.stream()
                    .filter(h -> !h.getId().equals(currentOrigId))
                    .map(h -> {
                        var vList = getAvailableVehiclesAtHub.apply(h);
                        Double dMeters = (originLat != null && originLng != null && h.getLatitude() != null && h.getLongitude() != null)
                                ? (double) Math.round(calculateDistanceKm(originLat, originLng, h.getLatitude(), h.getLongitude()) * 1000) : null;
                        return new JourneyHubInfo(h.getId(), h.getCode(), h.getName(), h.getLocation(), h.getLatitude(), h.getLongitude(), dMeters, vList.size(), getAvailableParkingSpacesAtHub.apply(h));
                    })
                    .filter(info -> info.availableVehicles() > 0)
                    .toList();
        }

        List<JourneyHubInfo> altDests = List.of();
        if (destParkingSpaces == 0) {
            final Long currentDestId = selectedDestHub.getId();
            altDests = activeHubs.stream()
                    .filter(h -> !h.getId().equals(currentDestId))
                    .map(h -> {
                        int pCount = getAvailableParkingSpacesAtHub.apply(h);
                        Double dMeters = (destLat != null && destLng != null && h.getLatitude() != null && h.getLongitude() != null)
                                ? (double) Math.round(calculateDistanceKm(destLat, destLng, h.getLatitude(), h.getLongitude()) * 1000) : null;
                        return new JourneyHubInfo(h.getId(), h.getCode(), h.getName(), h.getLocation(), h.getLatitude(), h.getLongitude(), dMeters, getAvailableVehiclesAtHub.apply(h).size(), pCount);
                    })
                    .filter(info -> info.availableParkingSpaces() > 0)
                    .toList();
        }

        String status = "OK";
        String message = "Hành trình sẵn sàng: Có xe khả dụng tại Hub xuất phát và có chỗ đỗ trống tại Hub đích.";
        if (originVehicles.isEmpty()) {
            status = "NO_VEHICLE_AT_ORIGIN";
            message = "Hub xuất phát hiện hết xe khả dụng. Vui lòng chọn Hub lân cận.";
        } else if (destParkingSpaces == 0) {
            status = "NO_PARKING_AT_DESTINATION";
            message = "Hub đích hiện hết chỗ đỗ để trả xe. Vui lòng chọn Hub trả xe thay thế.";
        }

        VehicleView bestVehicle = originVehicles.isEmpty() ? null : originVehicles.get(0);

        return new JourneyRecommendation(status, message, originInfo, destInfo, bestVehicle, tripDistanceKm, estimatedMinutes, altOrigins, altDests);
    }

    @GetMapping("/vehicles/{id}/detail")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner','Operator','Admin')")
    @Transactional(readOnly = true)
    public VehicleView detail(@PathVariable Long id) {
        return view(vehicles.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    private boolean fresh(Vehicle v) {
        var now = OffsetDateTime.now(clock);
        var at = v.getLastTelemetryAt();
        return at != null && !at.plus(freshness).isBefore(now) && !at.isAfter(now.plusSeconds(5));
    }

    private VehicleView view(Vehicle v) {
        var result = eligibility.evaluateVehicleForReserveOrPickup(v);
        boolean available = result.eligible() && fresh(v) && v.getStatus() == VehicleStatus.Available && v.getCurrentHub() != null && v.getCurrentHub().getOperationalStatus() == HubOperationalStatus.ACTIVE;
        return new VehicleView(v.getId(), v.getCode(), v.getLicensePlate(), v.getVehicleType().getName(), v.getCurrentHub() == null ? null : v.getCurrentHub().getId(),
                v.getCurrentHub() == null ? null : v.getCurrentHub().getName(), v.getBatteryLevel(), v.getStatus().name(), available,
                available ? "OK" : !fresh(v) ? "STALE_DATA" : result.eligible() ? "NOT_AVAILABLE" : result.reasonCode(),
                v.getLastTelemetryAt(), v.getResourceVersion(), v.getAllocationVersion());
    }
}
