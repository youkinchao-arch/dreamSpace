package com.dreamspace.admin.settings;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/system-settings/pricing")
public class PricingSettingsAdminController {
  private final PricingSettingsService pricing;
  public PricingSettingsAdminController(PricingSettingsService pricing) { this.pricing=pricing; }
  @GetMapping("/{type}") public PricingSettingsService.Settings get(@PathVariable String type) { return pricing.get(type); }
  @PutMapping("/{type}") public PricingSettingsService.Settings save(@PathVariable String type,
      @RequestBody PricingSettingsService.Input input,HttpServletRequest request) {
    Object actor=request.getAttribute("dreamspace.admin.employeeNo");
    return pricing.save(type,input,actor==null?"admin":actor.toString());
  }
}
