package com.room209.semh.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.*;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.*;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
    info =
        @Info(
            title = "Smart E-Mobility Hub — BE02",
            version = "1",
            description =
                "Session cookie authentication. Fetch /api/v1/auth/csrf before writes and again"
                    + " after login/logout; send the returned headerName/token. Operational"
                    + " telemetry is SIMULATED, What-if results are isolated."),
    security = @SecurityRequirement(name = "cookieAuth"))
@SecurityScheme(
    name = "cookieAuth",
    type = SecuritySchemeType.APIKEY,
    in = SecuritySchemeIn.COOKIE,
    paramName = "JSESSIONID")
public class OpenApiConfig {}
