package com.lumem.hgest.model.client;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClientRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 30) String phone,
        @Email @Size(max = 255) String email,
        @Size(max = 30) String document
) { }
