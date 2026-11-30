package pt.ipportalegre.estgd.ei.es.projectnotification.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import pt.ipportalegre.estgd.ei.es.projectnotification.dto.NotificationRequest;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;

import java.util.List;
import java.util.regex.Pattern;

public class NotificationRequestValidator
        implements ConstraintValidator<ValidNotificationRequest, NotificationRequest> {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern SMS = Pattern.compile("\\+[1-9][0-9]{1,14}");

    @Override
    public boolean isValid(NotificationRequest request, ConstraintValidatorContext context) {
        NotificationChannel channel = request.getChannel();

        if (channel == null || !channel.requiresRecipients()) {
            return true;
        }

        List<String> recipients = request.getRecipients();
        if (recipients == null || recipients.isEmpty()) {
            return reject(context, "Enter at least one recipient");
        }

        if (channel == NotificationChannel.SMS) {
            if (recipients.size() != 1) {
                return reject(context, "Enter exactly one phone number for SMS");
            }

            String number = recipients.getFirst();
            if (number == null || !SMS.matcher(number).matches()) {
                return reject(context, "Enter a phone number in international format, e.g. +351912345678");
            }

            return true;
        }

        if (recipients.stream().anyMatch(r -> r == null || !EMAIL.matcher(r.trim()).matches())) {
            return reject(context, "Invalid email address");
        }

        return true;
    }

    private boolean reject(ConstraintValidatorContext context, String message) {
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(message)
                .addPropertyNode("recipients")
                .addConstraintViolation();
        return false;
    }
}