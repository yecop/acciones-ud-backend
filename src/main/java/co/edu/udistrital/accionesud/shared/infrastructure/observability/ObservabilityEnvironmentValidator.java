package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;

import java.util.Set;

@Component
public class ObservabilityEnvironmentValidator {
    private static final Set<String> ALLOWED = Set.of("dev", "staging", "prod", "test");

    public ObservabilityEnvironmentValidator(@Value("${accionesud.environment:}") String environment,
                                             Environment springEnvironment) {
        if (!ALLOWED.contains(environment)) {
            throw new IllegalStateException("ACCIONESUD_ENVIRONMENT debe ser dev, staging, prod o test");
        }
        for (String expected : Set.of("staging", "prod", "test")) {
            if (springEnvironment.acceptsProfiles(org.springframework.core.env.Profiles.of(expected))
                    && !expected.equals(environment)) {
                throw new IllegalStateException("ACCIONESUD_ENVIRONMENT debe coincidir con el perfil " + expected);
            }
        }
    }
}
