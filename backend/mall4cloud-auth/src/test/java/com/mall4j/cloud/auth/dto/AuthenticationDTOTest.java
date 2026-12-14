package com.mall4j.cloud.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticationDTOTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void captchaMayBeOmittedUntilChallengeIsRequired() {
        AuthenticationDTO dto = validRequest();

        assertTrue(validator.validate(dto).isEmpty());
    }

    @Test
    void suppliedCaptchaMustBeNonBlankAndWithinContractLength() {
        AuthenticationDTO blank = validRequest();
        blank.setCaptchaVerification("   ");

        assertEquals(1, validator.validateProperty(blank, "captchaVerification").size());

        AuthenticationDTO tooLong = validRequest();
        tooLong.setCaptchaVerification("x".repeat(4097));

        assertEquals(1, validator.validateProperty(tooLong, "captchaVerification").size());
    }

    private AuthenticationDTO validRequest() {
        AuthenticationDTO dto = new AuthenticationDTO();
        dto.setPrincipal("19900000000");
        dto.setCredentials("Morrow-demo-1");
        dto.setSysType(0);
        return dto;
    }
}
