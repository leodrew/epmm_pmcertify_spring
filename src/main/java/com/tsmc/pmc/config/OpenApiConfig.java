package com.tsmc.pmc.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI epmmPmCertifyOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("EPMM PM Certify API")
                        .version("v1")
                        .description("""
                                Backend service for the EPMM PM Certify module.
                                
                                **Path prefix.** Every endpoint lives under `/rs/EpmmPmCertify/api/v1/`.
                                
                                **Envelope.** Every response uses the `ApiResponse` envelope:
                                ```
                                { "success": true|false, "result": <payload>|null, "err": "<message>"|"" }
                                ```
                                
                                **Error format.** `err` follows `<ControllerName>.<methodName>.failed.: <reason>`
                                for controller-level errors, or `<ServiceName>.<methodName>.failed.: <reason>`
                                for service-level errors.
                                """)
                        .contact(new Contact().name("EPMM PM Team").email("epmm-pm@tsmc.com")))
                .servers(List.of(
                        new Server().url("/").description("Same-host (relative)")
                ))
                .components(new Components()
                        .addResponses("ValidationError", new ApiResponse()
                                .description("Validation error ??see `err` field for the specific reason")
                                .content(new Content().addMediaType("application/json",
                                        new MediaType().example("""
                                                {
                                                  "success": false,
                                                  "result": null,
                                                  "err": "<ControllerName>.<methodName>.failed.: <reason>"
                                                }"""))))
                        .addResponses("InternalError", new ApiResponse()
                                .description("Internal error ??DB exception, external service down, etc.")
                                .content(new Content().addMediaType("application/json",
                                        new MediaType().example("""
                                                {
                                                  "success": false,
                                                  "result": null,
                                                  "err": "<ServiceName>.<methodName>.failed.: <root cause>"
                                                }""")))));
    }
}