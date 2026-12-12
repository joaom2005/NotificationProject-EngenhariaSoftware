package com.code.example.clientc;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
public class NotificationApi {
    private final RestClient client;
    private final String apiUrl;
    private final String tokenUrl;
    private final String secret;

    NotificationApi(@Value("${client.api-url}") String apiUrl,
                    @Value("${client.token-url}") String tokenUrl,
                    @Value("${client.secret}") String secret) {
        this.apiUrl = apiUrl;
        this.tokenUrl = tokenUrl;
        this.secret = secret;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        client = RestClient.builder().requestFactory(factory).build();
    }

    Long create(String subject, String message, String priority) {
        String token = token();
        try {
            var result = client.post().uri(apiUrl)
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new Submission(subject, message, "CONSOLE", priority))
                    .retrieve().body(Accepted.class);
            if (result == null || result.id() == null) {
                throw new Failure("A API não devolveu o ID da notificação.");
            }
            return result.id();
        } catch (RestClientException exception) {
            throw apiFailure(exception);
        }
    }

    Result find(long id) {
        String token = token();
        try {
            var result = client.get().uri(apiUrl + "/{id}", id)
                    .headers(headers -> headers.setBearerAuth(token))
                    .retrieve().body(Result.class);
            if (result == null) {
                throw new Failure("A API devolveu uma resposta vazia.");
            }
            return result;
        } catch (RestClientException exception) {
            throw apiFailure(exception);
        }
    }

    private String token() {
        if (secret.isBlank()) {
            throw new Failure("Define NOTIFICATION_CLIENT_C_SECRET no processo da aplicação.");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", "CLIENT_C");
        form.add("client_secret", secret);
        try {
            var result = client.post().uri(tokenUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(Token.class);
            if (result == null || result.access_token() == null || result.access_token().isBlank()) {
                throw new Failure("O Keycloak não devolveu um token de acesso.");
            }
            return result.access_token();
        } catch (RestClientResponseException exception) {
            throw new Failure("O Keycloak rejeitou o pedido de token (HTTP "
                    + exception.getStatusCode().value() + ").");
        } catch (RestClientException exception) {
            throw new Failure("Não foi possível obter um token do Keycloak.");
        }
    }

    private Failure apiFailure(RestClientException exception) {
        if (exception instanceof RestClientResponseException response) {
            return switch (response.getStatusCode().value()) {
                case 400 -> new Failure("A API rejeitou os dados da notificação.");
                case 401 -> new Failure("A API rejeitou o token de acesso.");
                case 403 -> new Failure("O CLIENT_C não tem permissão para esta operação.");
                case 404 -> new Failure("Não foi encontrada uma notificação com esse ID para o CLIENT_C.");
                default -> new Failure("A API devolveu HTTP " + response.getStatusCode().value() + ".");
            };
        }
        return new Failure("Não foi possível concluir o pedido ao Serviço de Notificações.");
    }

    record Submission(String subject, String message, String channel, String priority) {}
    record Accepted(Long id) {}
    record Token(String access_token) {}
    public record Attempt(int attemptNumber, String attemptedAt, boolean success, String errorMessage) {}
    public record Result(Long id, String sourceApplication, String status, int attemptCount,
                         List<Attempt> attempts) {}

    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
