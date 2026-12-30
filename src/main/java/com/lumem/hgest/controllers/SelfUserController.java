package com.lumem.hgest.controllers;

import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.model.user.UserDTO;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@Transactional
@RequestMapping("api/user/self")
public class SelfUserController {

    StoredUserRepository storedUserRepository;
    PasswordEncoder passwordEncoder;

    public SelfUserController(StoredUserRepository storedUserRepository, PasswordEncoder passwordEncoder) {
        this.storedUserRepository = storedUserRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @PostMapping("/update")
    public ResponseEntity<?> updateSelf(@Valid @RequestBody UpdateSelfRequest request, @AuthenticationPrincipal SecurityUser caller){

        long id = caller.getId();

        StoredUser user = storedUserRepository.getReferenceById(id);

        if (request.currentPassword() == null || !passwordEncoder.matches(request.currentPassword(),user.getHash()))
            throw new ApiException(ErrorCode.WRONG_PASSWORD);

        if (request.name() != null && !request.name().equals(user.getUserName()) && request.name().contains("@"))
            throw new ApiException(ErrorCode.USER_NAME_HAS_AT);

        String email = StoredUser.normalizeEmail(request.email());

        if (email != null && !email.equals(user.getEmail()) && storedUserRepository.existsByEmail(email))
            throw new ApiException(ErrorCode.EMAIL_TAKEN);

        boolean dirty = false;
        if (request.name() != null && !request.name().isEmpty()) {

            if (!request.name().equals(user.getUserName()) && storedUserRepository.existsByUserNameIgnoreCaseAndIdNot(request.name(), id))
                throw new ApiException(ErrorCode.USER_NAME_TAKEN);

            user.setUserName(request.name());
            dirty = true;
        }

        if (request.email() != null){
            user.setEmail(email);
            dirty = true;
        }
        if (request.newPassword() != null && !request.newPassword().isEmpty()){
            user.setHash(passwordEncoder.encode(request.newPassword()));
            dirty = true;
        }
        if (dirty)
            storedUserRepository.save(user);

        return ResponseEntity.ok().build();
    }

    @GetMapping("")
    public UserDTO getSelf(@AuthenticationPrincipal SecurityUser caller){

        return new UserDTO(storedUserRepository.getReferenceById(caller.getId()));
    }

    public record UpdateSelfRequest(@Nullable String name, @Nullable String newPassword, String currentPassword, @Nullable @Email String email) {}

}
