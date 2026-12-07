package com.phongkham.server;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class TestOtp {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Challenge> CHALLENGES = new HashMap<>();

    private TestOtp() {}

    static JSONObject request(String purpose, String target, boolean deliver) {
        String configured = System.getenv("CLINIC_TEST_OTP_DIR");
        if (configured == null || configured.isBlank()) {
            return ClinicProtocol.error("BUSINESS_RULE", "Môi trường này chưa cấu hình kênh OTP kiểm thử.");
        }

        long now = Instant.now().getEpochSecond();
        CHALLENGES.values().removeIf(challenge -> {
            if (challenge.expiresAt > now) return false;
            challenge.removeFile();
            return true;
        });
        if (CHALLENGES.size() >= 500 || CHALLENGES.values().stream().anyMatch(challenge ->
                challenge.target.equals(target) && challenge.purpose.equals(purpose) && challenge.createdAt + 60 > now)) {
            return ClinicProtocol.error("RATE_LIMIT", "Vui lòng chờ trước khi yêu cầu mã mới.");
        }

        String challengeId = UUID.randomUUID().toString();
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        Path message = null;
        if (deliver) {
            Path directory = Path.of(configured);
            try {
                Files.createDirectories(directory);
                message = directory.resolve(challengeId + ".txt");
                Files.writeString(message, code + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            } catch (IOException e) {
                return ClinicProtocol.error("INTERNAL_ERROR", "Không thể gửi mã kiểm thử.");
            }
        }
        CHALLENGES.put(challengeId, new Challenge(purpose, target, code, now, message));
        JSONObject response = ClinicProtocol.ok();
        response.put("data", new JSONObject().put("challengeId", challengeId));
        return response;
    }

    static boolean verify(String purpose, String target, String id, String candidate) {
        Challenge challenge = CHALLENGES.get(id);
        if (challenge == null || challenge.expiresAt <= Instant.now().getEpochSecond()
                || !challenge.purpose.equals(purpose) || !challenge.target.equals(target)) return false;
        boolean match = challenge.message != null && candidate.matches("[0-9]{6}")
                && MessageDigest.isEqual(challenge.code.getBytes(StandardCharsets.US_ASCII),
                candidate.getBytes(StandardCharsets.US_ASCII));
        if (match || ++challenge.attempts >= 5) {
            CHALLENGES.remove(id);
            challenge.removeFile();
        }
        return match;
    }

    private static final class Challenge {
        final String purpose;
        final String target;
        final String code;
        final long createdAt;
        final long expiresAt;
        final Path message;
        int attempts;

        void removeFile() {
            try {
                if (message != null) Files.deleteIfExists(message);
            } catch (IOException e) {
                System.err.println("Không thể dọn mã OTP kiểm thử đã hết hiệu lực.");
            }
        }

        Challenge(String purpose, String target, String code, long now, Path message) {
            this.purpose = purpose;
            this.target = target;
            this.code = code;
            this.createdAt = now;
            this.expiresAt = now + 300;
            this.message = message;
        }
    }
}
