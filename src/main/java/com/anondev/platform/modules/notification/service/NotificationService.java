package com.anondev.platform.modules.notification.service;

import com.anondev.platform.modules.notification.dto.NotificationResponse;
import com.anondev.platform.modules.notification.entity.Notification;

import java.util.List;
import java.util.UUID;

public interface NotificationService {
    Notification createNotification(UUID userId, String type, String title, String message, UUID referenceId);
    List<NotificationResponse> getMyNotifications(String userEmail);
    void markAsRead(String userEmail, UUID notificationId);
    void markAllAsRead(String userEmail);
}
