package com.room209.semh.api.controller;
import com.room209.semh.service.ResourceManagementService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/admin")
public class AdminResourceController {
    private final ResourceManagementService service;
    public AdminResourceController(ResourceManagementService service){this.service=service;}
    @GetMapping("/vehicles") public ResourceManagementService.Page<ResourceManagementService.VehicleView> vehicles(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return service.vehicles(page,size);}
    @GetMapping("/charging-points") public ResourceManagementService.Page<ResourceManagementService.PointView> points(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return service.points(page,size);}
    @GetMapping("/vehicle-types") public ResourceManagementService.Page<ResourceManagementService.TypeView> types(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return service.types(page,size);}
    @PostMapping("/vehicles") @ResponseStatus(HttpStatus.CREATED) public ResourceManagementService.VehicleView createVehicle(Authentication a,@Valid @RequestBody ResourceManagementService.CreateVehicle p){return service.createVehicle(a.getName(),p);}
    @PostMapping("/charging-points") @ResponseStatus(HttpStatus.CREATED) public ResourceManagementService.PointView createPoint(Authentication a,@Valid @RequestBody ResourceManagementService.CreatePoint p){return service.createPoint(a.getName(),p);}
    @PostMapping("/vehicle-types") @ResponseStatus(HttpStatus.CREATED) public ResourceManagementService.TypeView createType(Authentication a,@Valid @RequestBody ResourceManagementService.CreateType p){return service.createType(a.getName(),p);}
    @PutMapping("/vehicles/{id}") public ResourceManagementService.VehicleView updateVehicle(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.UpdateVehicle p){return service.updateVehicle(a.getName(),id,p);}
    @PutMapping("/charging-points/{id}") public ResourceManagementService.PointView updatePoint(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.UpdatePoint p){return service.updatePoint(a.getName(),id,p);}
    @PostMapping("/vehicles/{id}/decommission") public ResourceManagementService.VehicleView decommissionVehicle(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.Decommission p){return service.decommissionVehicle(a.getName(),id,p);}
    @PostMapping("/charging-points/{id}/decommission") public ResourceManagementService.PointView decommissionPoint(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.Decommission p){return service.decommissionPoint(a.getName(),id,p);}
    @PostMapping("/vehicles/{id}/recommission") public ResourceManagementService.VehicleView recommissionVehicle(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.Decommission p){return service.recommissionVehicle(a.getName(),id,p);}
    @PostMapping("/charging-points/{id}/recommission") public ResourceManagementService.PointView recommissionPoint(Authentication a,@PathVariable Long id,@Valid @RequestBody ResourceManagementService.Decommission p){return service.recommissionPoint(a.getName(),id,p);}
}
