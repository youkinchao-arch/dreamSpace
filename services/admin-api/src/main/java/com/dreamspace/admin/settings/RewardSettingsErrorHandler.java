package com.dreamspace.admin.settings;

import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// Resolve these errors before the catch-all admin advice. Other settings keep their current handlers.
@Order(0)
@RestControllerAdvice(assignableTypes = RewardSettingsAdminController.class)
public class RewardSettingsErrorHandler extends SystemSettingsErrorHandler {}
