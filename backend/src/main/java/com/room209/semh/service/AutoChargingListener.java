package com.room209.semh.service;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.ChargingSession;
import com.room209.semh.domain.repository.*;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class AutoChargingListener {
    private static final Logger log=LoggerFactory.getLogger(AutoChargingListener.class);
    private final TripRepository trips;private final VehicleRepository vehicles;private final ChargingSessionRepository sessions;private final TransactionTemplate transaction;
    public AutoChargingListener(TripRepository trips,VehicleRepository vehicles,ChargingSessionRepository sessions,PlatformTransactionManager manager){this.trips=trips;this.vehicles=vehicles;this.sessions=sessions;this.transaction=new TransactionTemplate(manager);this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    @TransactionalEventListener
    public void handle(TripService.LowBatteryReturned event){
        try{transaction.executeWithoutResult(status->{
            var trip=trips.findById(event.tripId()).orElseThrow();var v=vehicles.findForUpdate(trip.getVehicle().getId()).orElseThrow();
            var open=List.of(ChargingSessionStatus.Queued,ChargingSessionStatus.Scheduled,ChargingSessionStatus.Active,ChargingSessionStatus.Paused);
            if(!sessions.existsByVehicleIdAndStatusIn(v.getId(),open)){
                var s=new ChargingSession();s.setCode("CH-"+UUID.randomUUID().toString().substring(0,18).toUpperCase(Locale.ROOT));s.setVehicle(v);s.setUser(trip.getUser());s.setHub(trip.getEndHub());s.setRequestSource(ChargingRequestSource.AUTO_POST_RETURN);s.setBatteryAtRequest(v.getBatteryLevel());sessions.saveAndFlush(s);
            }
            trip.setAutoChargingTriggered(true);trip.setAutoChargingError(null);trips.saveAndFlush(trip);
        });}catch(RuntimeException ex){
            log.warn("Automatic charging request failed for trip {}",event.tripId(),ex);
            transaction.executeWithoutResult(status->trips.findById(event.tripId()).ifPresent(t->{t.setAutoChargingError("Không tạo được yêu cầu sạc tự động; cần xử lý sạc.");trips.save(t);}));
        }
    }
}
