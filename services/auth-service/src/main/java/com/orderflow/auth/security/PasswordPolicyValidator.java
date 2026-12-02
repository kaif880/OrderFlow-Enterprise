package com.orderflow.auth.security;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import org.springframework.stereotype.Component;

/**
 * Enforces strong password complexity for provisioned accounts and password changes.
 */
@Component
public class PasswordPolicyValidator {

    private static final int MIN_LENGTH = 12;

    public void validate(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < MIN_LENGTH) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Password must be at least 12 characters long"
            );
        }
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        boolean hasSpecial = false;

        for (char c : rawPassword.toCharArray()) {
            if (Character.isUpperCase(c)) hasUpper = true;
            else if (Character.isLowerCase(c)) hasLower = true;
            else if (Character.isDigit(c)) hasDigit = true;
            else if (!Character.isWhitespace(c)) hasSpecial = true;
        }

        if (!(hasUpper && hasLower && hasDigit && hasSpecial)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Password must include uppercase, lowercase, numeric, and special characters"
            );
        }
    }
}
