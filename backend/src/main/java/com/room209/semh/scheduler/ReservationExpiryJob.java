package com.room209.semh.scheduler;

import com.room209.semh.common.enums.ReservationStatus;
import com.room209.semh.common.enums.ReservationType;
import com.room209.semh.domain.repository.ReservationRepository;
import com.room209.semh.service.LocalReservationService;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReservationExpiryJob {
    private static final Logger log=LoggerFactory.getLogger(ReservationExpiryJob.class);
    private final ReservationRepository reservations;
    private final LocalReservationService service;
    private final Clock clock;
    public ReservationExpiryJob(ReservationRepository reservations,LocalReservationService service,Clock clock) { this.reservations=reservations; this.service=service; this.clock=clock; }
    @Scheduled(fixedDelay=30000)
    public void expire() {
        var now = OffsetDateTime.now(clock);
        for(var r:reservations.findByStatusAndExpiresAtBefore(ReservationStatus.Confirmed,now)) {
            try { service.expire(r.getId()); } catch(RuntimeException ex) { log.warn("Could not expire reservation {}",r.getId(),ex); }
        }
        for(var r:reservations.findByReservationTypeAndStatusAndEndTimeBefore(ReservationType.PRIVATE_PARKING_ADVANCE,ReservationStatus.Active,now)) {
            try { service.autoCompleteOverdueParking(r.getId()); } catch(RuntimeException ex) { log.warn("Could not auto-checkout parking reservation {}",r.getId(),ex); }
        }
    }
}
