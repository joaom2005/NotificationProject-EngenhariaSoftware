package com.code.example.clientc;

import java.util.Set;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class NotificationPage {
    private static final Set<String> PRIORITIES = Set.of("LOW", "NORMAL", "HIGH");
    private final NotificationApi api;

    NotificationPage(NotificationApi api) {
        this.api = api;
    }

    @GetMapping("/")
    String page(@RequestParam(name = "id", required = false) String id, Model model) {
        if (id != null) {
            model.addAttribute("lookup", id);
            try {
                long notificationId = Long.parseLong(id);
                if (notificationId < 1) {
                    throw new NumberFormatException();
                }
                model.addAttribute("result", api.find(notificationId));
            } catch (NumberFormatException exception) {
                model.addAttribute("lookupError", "Indica um identificador inteiro positivo.");
            } catch (NotificationApi.Failure exception) {
                model.addAttribute("lookupError", exception.getMessage());
            }
        }
        return "index";
    }

    @PostMapping("/notifications")
    String create(@RequestParam("subject") String subject,
                  @RequestParam("message") String message,
                  @RequestParam("priority") String priority,
                  Model model, RedirectAttributes redirect) {
        try {
            if (subject.isBlank() || message.isBlank() || !PRIORITIES.contains(priority)) {
                throw new NotificationApi.Failure("Preenche o assunto, a mensagem e a prioridade.");
            }
            redirect.addFlashAttribute("createdId", api.create(subject, message, priority));
            return "redirect:/";
        } catch (NotificationApi.Failure exception) {
            model.addAttribute("submitError", exception.getMessage());
            model.addAttribute("subject", subject);
            model.addAttribute("message", message);
            model.addAttribute("priority", priority);
            return "index";
        }
    }
}
