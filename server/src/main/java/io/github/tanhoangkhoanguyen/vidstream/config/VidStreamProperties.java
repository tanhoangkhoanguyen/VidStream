package io.github.tanhoangkhoanguyen.vidstream.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Binding the role to an enum makes a typo fail startup instead of activating no profile.
 *
 * @param tokenKey base64 of 32 random bytes; encrypts Box tokens at rest; web role only
 * @param domain public host of VidStream; dataset {@code x} lives on {@code x.<domain>}; web and
 *     operator roles
 */
@ConfigurationProperties("vidstream")
public record VidStreamProperties(Role role, String tokenKey, String domain) {

  public enum Role {
    WEB,
    WORKER,
    OPERATOR
  }
}
