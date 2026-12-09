package com.backendev.notificationservice.service;

import com.backendev.notificationservice.dto.NotificationEvent;
import lombok.AllArgsConstructor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
@AllArgsConstructor
public class EmailService {
    private final JavaMailSender mailSender;

    public void sendEmail(NotificationEvent event) {
        SimpleMailMessage mailMessage = new SimpleMailMessage();
        mailMessage.setTo(event.getEmail());
        mailMessage.setSubject(event.getSubject());
        mailMessage.setText(event.getMessage());
        // Propagate SMTP failures; the durable delivery worker owns retry state.
        mailSender.send(mailMessage);
    }
}
