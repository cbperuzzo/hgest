package com.lumem.hgest.controllers;

import com.lumem.hgest.model.role.RoleEnum;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.model.user.UserDTO;
import com.lumem.hgest.repository.RefreshTokenRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("api/user")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class UserController {

    PasswordEncoder passwordEncoder;
    StoredUserRepository storedUserRepository;
    RefreshTokenRepository refreshTokenRepository;
    ServiceRepository serviceRepository;

    public UserController(PasswordEncoder passwordEncoder, StoredUserRepository storedUserRepository, RefreshTokenRepository refreshTokenRepository, ServiceRepository serviceRepository) {
        this.passwordEncoder = passwordEncoder;
        this.storedUserRepository = storedUserRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.serviceRepository = serviceRepository;
    }

    @PostMapping("/create")
    public UserDTO create(@Valid @RequestBody CreateRequest request, @AuthenticationPrincipal SecurityUser caller){

        RoleEnum newRole = RoleEnum.getRoleByName(request.role());
        RoleEnum creatorRole = caller.getRole();

        if (newRole == null)
            throw new ApiException(ErrorCode.ROLE_NOT_FOUND);

        if (!creatorRole.hasControlOver(newRole))
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);

        if (request.name().isEmpty() || request.password().isEmpty())
            throw new ApiException(ErrorCode.REQUIRED_FIELDS);

        if (storedUserRepository.existsByUserName(request.name()))
            throw new ApiException(ErrorCode.USER_NAME_TAKEN);

        if (request.name().contains("@"))
            throw new ApiException(ErrorCode.USER_NAME_HAS_AT);

        String email = StoredUser.normalizeEmail(request.email());

        if (email != null && storedUserRepository.existsByEmail(email))
            throw new ApiException(ErrorCode.EMAIL_TAKEN);

        StoredUser newUser = new StoredUser();
        newUser.setUserName(request.name());
        newUser.setEmail(email);
        newUser.setHash(passwordEncoder.encode(request.password()));
        newUser.setRole(newRole);
        newUser.setActive(true);

        return new UserDTO(storedUserRepository.save(newUser));
    }

    @PatchMapping("/update/{id}")
    public UserDTO update(@PathVariable("id") Long id, @Valid @RequestBody UpdateRequest request, @AuthenticationPrincipal SecurityUser caller){

        RoleEnum actorRole = caller.getRole();
        StoredUser target = controlled(id, actorRole);

        RoleEnum newRole = RoleEnum.getRoleByName(request.role());

        if (newRole != null && !actorRole.hasControlOver(newRole))
            throw new ApiException(ErrorCode.ROLE_NOT_ALLOWED);

        if (request.name() != null && !request.name().equals(target.getUserName()) && request.name().contains("@"))
            throw new ApiException(ErrorCode.USER_NAME_HAS_AT);

        String email = StoredUser.normalizeEmail(request.email());

        if (email != null && !email.equals(target.getEmail()) && storedUserRepository.existsByEmail(email))
            throw new ApiException(ErrorCode.EMAIL_TAKEN);

        if (newRole != null)
            target.setRole(newRole);

        if (request.name() != null  && !request.name().isEmpty()) {

            if (!request.name().equals(target.getUserName()) && storedUserRepository.existsByUserName(request.name()))
                throw new ApiException(ErrorCode.USER_NAME_TAKEN);

            target.setUserName(request.name());
        }

        if (request.email() != null)
            target.setEmail(email);

        if (request.password() != null  && !request.password().isEmpty())
            target.setHash(passwordEncoder.encode(request.password()));

        return new UserDTO(storedUserRepository.save(target));

    }

    @PatchMapping("disable/{id}")
    public ResponseEntity<?> disable(@PathVariable("id") Long id, @AuthenticationPrincipal SecurityUser caller){

        StoredUser target = controlled(id, caller.getRole());

        target.setActive(false);

        refreshTokenRepository.revokeAllActiveByUser(target.getId(), Instant.now());

        return ResponseEntity.ok().build();
    }

    @PatchMapping("enable/{id}")
    public UserDTO enable(@PathVariable("id") Long id, @AuthenticationPrincipal SecurityUser caller){

        StoredUser target = controlled(id, caller.getRole());

        target.setActive(true);

        return new UserDTO(storedUserRepository.save(target));
    }

    @GetMapping
    public Page<UserDTO> search(
            @RequestParam(required = false) String name,
            Pageable pageable){

        Page<StoredUser> page;

        if (name == null || name.isBlank()) {
            page = storedUserRepository.findAll(pageable);
        } else {
            page = storedUserRepository
                    .findByUserNameContainingIgnoreCase(name, pageable);
        }

        return page.map(UserDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public UserDTO getById(@PathVariable Long id){

        return storedUserRepository.findById(id)
                .map(UserDTO::new)
                .orElseThrow(() -> new ApiException(ErrorCode.USER_NOT_FOUND));
    }

    @GetMapping("/service/{serviceId}")
    public List<UserDTO> getByService(@PathVariable("serviceId") long serviceId){

        if (!serviceRepository.existsById(serviceId))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        return storedUserRepository.findByAssignedServicesId(serviceId)
                .stream()
                .map(UserDTO::new)
                .toList();
    }

    private StoredUser controlled(Long id, RoleEnum actorRole){

        StoredUser target = storedUserRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.USER_NOT_FOUND));

        if (!actorRole.hasControlOver(target.getRole()))
            throw new ApiException(ErrorCode.NO_AUTHORITY);

        return target;
    }

    public record UpdateRequest(@Nullable String name,@Nullable String password,@Nullable String role,@Nullable @Email String email) {}
    public record CreateRequest(@NotNull String name,@NotNull String password,@NotNull String role,@Nullable @Email String email) {}
}
