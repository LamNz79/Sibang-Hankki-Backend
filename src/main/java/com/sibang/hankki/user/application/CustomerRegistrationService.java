package com.sibang.hankki.user.application;

import com.sibang.hankki.user.adapter.out.persistence.entity.UserEntity;
import com.sibang.hankki.user.adapter.out.persistence.repository.UserAuthenticationRepository;
import com.sibang.hankki.user.application.exception.DuplicateEmailException;
import com.sibang.hankki.user.application.exception.DuplicateUseridException;
import com.sibang.hankki.user.application.exception.InvalidCustomerRegistrationException;
import com.sibang.hankki.user.application.port.in.RegisterCustomerUseCase;
import com.sibang.hankki.user.domain.PhoneNumber;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerRegistrationService implements RegisterCustomerUseCase {

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final UserAuthenticationRepository repository;
    private final PasswordEncoder passwordEncoder;

    public CustomerRegistrationService(
            UserAuthenticationRepository repository, PasswordEncoder passwordEncoder) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public RegisteredCustomer register(RegisterCustomerCommand command) {
        if (command == null) {
            throw new InvalidCustomerRegistrationException("Request body is required");
        }
        String userid = trim(command.userid());
        String email = trim(command.email());
        String name = trim(command.name());
        String phone = trim(command.phone());
        String password = command.password();
        validate(userid, email, name, phone, password);
        if (repository.existsByUserid(userid)) {
            throw new DuplicateUseridException();
        }
        // shortcut: two simultaneous sign-ups can both pass, add a unique index once existing duplicates are cleaned up
        if (repository.existsByEmailIgnoreCaseAndDeletedAtIsNull(email)) {
            throw new DuplicateEmailException();
        }

        UserEntity user = new UserEntity(userid, email, passwordEncoder.encode(password), name);
        user.updateProfile(name, email, phone);
        UserEntity saved;
        try {
            saved = repository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateUseridException();
        }
        return new RegisteredCustomer(
                saved.getId(), saved.getUserid(), saved.getEmail(), saved.getName(), saved.getRole());
    }

    private void validate(String userid, String email, String name, String phone, String password) {
        if (userid == null || userid.length() < 3 || userid.length() > 30) {
            throw new InvalidCustomerRegistrationException("userid must be between 3 and 30 characters");
        }
        if (name == null || name.length() > 120) {
            throw new InvalidCustomerRegistrationException("name is required and must be at most 120 characters");
        }
        if (email == null || email.length() > 320 || !EMAIL.matcher(email).matches()) {
            throw new InvalidCustomerRegistrationException("email must be valid and at most 320 characters");
        }
        if (phone == null || phone.length() > 30 || !PhoneNumber.isValid(phone)) {
            throw new InvalidCustomerRegistrationException("phone must be a complete phone number");
        }
        if (password == null
                || password.isBlank()
                || password.length() < 8
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidCustomerRegistrationException(
                    "password must be at least 8 characters and at most 72 UTF-8 bytes");
        }
    }

    private String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
