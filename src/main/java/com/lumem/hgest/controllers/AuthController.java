package com.lumem.hgest.controllers;

import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.security.token.JwtUtil;
import com.lumem.hgest.security.token.RefreshTokenService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("api/auth")
public class AuthController {

    private final AuthenticationManager authManager;
    private final JwtUtil jwtUtils;
    private final RefreshTokenService refreshTokenService;

    public AuthController(AuthenticationManager authManager, JwtUtil jwtUtils, RefreshTokenService refreshTokenService) {
        this.authManager = authManager;
        this.jwtUtils = jwtUtils;
        this.refreshTokenService = refreshTokenService;
    }

    @Deprecated
    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        try {
            Authentication auth = authManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.alias(), request.password())
            );

            SecurityUser user = (SecurityUser) auth.getPrincipal();

            String token = jwtUtils.generateAccessToken(user);
            return ResponseEntity.ok(new AccessToken(token));

        } catch (AuthenticationException e) {
            throw new ApiException(ErrorCode.BAD_CREDENTIALS);
        }

    }

    @PostMapping("/login/remember")
    public ResponseEntity<?> loginRemember(@Valid @RequestBody LoginRequest request) {
        try {
            Authentication auth = authManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.alias(), request.password())
            );

            SecurityUser user = (SecurityUser) auth.getPrincipal();

            String refreshToken = refreshTokenService.issue(user);
            String accessToken =  jwtUtils.generateAccessToken(user);

            return ResponseEntity.ok(new TokenPair(refreshToken,accessToken));

        } catch (AuthenticationException e) {
            throw new ApiException(ErrorCode.BAD_CREDENTIALS);
        }
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> loginRefresh(@Valid @RequestBody RefreshRequest request ){

        try {
            String newRefreshToken = refreshTokenService.refresh(request.refreshToken);
            String newAccessToken = jwtUtils.generateAccessToken(refreshTokenService.extractUser(request.refreshToken));
            return ResponseEntity.ok(new TokenPair(newRefreshToken,newAccessToken));
        }
        catch (Exception ignored){
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@Valid @RequestBody RefreshRequest request){

        try {
            refreshTokenService.revoke(request.refreshToken);
        }
        catch (Exception ignored){
        }

        // so that there's no way to check if a token id exists
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout/all")
    public ResponseEntity<?> logoutAll(@Valid @RequestBody RefreshRequest request){

        try {
            refreshTokenService.revokeAllSessions(request.refreshToken);
        }
        catch (Exception ignored){
        }

        // so that there's no way to check if a token id exists
        return ResponseEntity.noContent().build();
    }

    public record LoginRequest (@NotNull String alias,@NotNull String password){ }

    public record AccessToken(@NotNull String token) { }

    public record TokenPair(@NotNull String refresh,@NotNull String access) { }

    public record RefreshRequest(@NotNull String refreshToken){ }

}
