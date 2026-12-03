package io.github.tanhoangkhoanguyen.vidstream.operator;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The dataset operator.
 *
 * @param idle how long a dataset's Label Studio runs unused before it is stopped
 */
@ConfigurationProperties("vidstream.operator")
record OperatorProperties(@DefaultValue("60m") Duration idle) {}
