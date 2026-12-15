package com.xiaozhi.platform.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

record DeviceConfig(
        @NotNull @Size(max=64) String nickname,
        @NotNull @Valid Persona persona,
        @NotNull @Valid Voice voice,
        @NotNull @Valid Audio audio,
        @NotNull @Valid Face face,
        @Valid ChatHistory chatHistory) {
    record ChatHistory(@NotNull Boolean enabled) {}
    DeviceConfig {
        if (chatHistory == null) chatHistory = new ChatHistory(true);
    }
    record Persona(@NotBlank @Size(max=32) String name,
                   @NotNull @Size(max=1024) String prompt,
                   @NotNull @Pattern(regexp="zh-CN|en-US|ja-JP") String language,
                   @NotNull @Size(max=128) String greeting) {}
    record Voice(@NotNull @Pattern(regexp="apiyi") String provider,
                 @NotNull @Size(max=64) String voiceId) {}
    record Audio(@NotNull @Min(0) @Max(100) Integer volume) {}
    record Face(@NotNull @Pattern(regexp="NEUTRAL|HAPPY|ANGRY|SAD|SLEEPY|DOUBTFUL|COLD|HOT") String preset,
                @NotNull @Valid Colors colors) {}
    record Colors(@NotNull @Pattern(regexp="#[0-9a-fA-F]{6}") String primary,
                  @NotNull @Pattern(regexp="#[0-9a-fA-F]{6}") String secondary) {}

    static final DeviceConfig DEFAULT = new DeviceConfig("", new Persona("小智", "", "zh-CN", ""),
            new Voice("apiyi", ""), new Audio(50), new Face("NEUTRAL", new Colors("#ffffff", "#000000")), new ChatHistory(true));
}
