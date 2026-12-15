package com.xiaozhi.platform.auth;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MailConfigurationTest {
    @Test
    void onlyStandaloneDevCanLogCodes() {
        var environment = new MockEnvironment();
        var config = new MailConfiguration();
        for (String[] profiles : new String[][]{{}, {"prod"}, {"dev","prod"}}) {
            environment.setActiveProfiles(profiles);
            assertThatIllegalArgumentException().isThrownBy(() ->
                    config.delivery(environment, "log", "", 465, "", "", "", true));
        }
        environment.setActiveProfiles("dev");
        assertThat(config.delivery(environment, "log", "", 465, "", "", "", true)).isNotNull();
    }
}
