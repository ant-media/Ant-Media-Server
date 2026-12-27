package io.antmedia.webrtc.adaptor;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.antmedia.test.UnitTestBase;

@Tag("fast")
class RTMPAdaptorIceServersTest extends UnitTestBase<RTMPAdaptor> {

    @Test
    void legacyTurnIsAddedOnceWithCredentials() {
        RTMPAdaptor adaptor = new RTMPAdaptor("rtmp://localhost/live/test", null, 480);
        adaptor.setStunServerUri("turn:relay.example.org", "user", "secret");

        assertThat(adaptor.buildIceServers()).singleElement().satisfies(server -> {
            assertThat(server.urls).containsExactly("turn:relay.example.org");
            assertThat(server.username).isEqualTo("user");
            assertThat(server.password).isEqualTo("secret");
        });
    }

    @Test
    void legacyStunWorksWithoutCredentials() {
        RTMPAdaptor adaptor = new RTMPAdaptor("rtmp://localhost/live/test", null, 480);
        adaptor.setStunServerUri("stun:stun.example.org", null, null);

        assertThat(adaptor.buildIceServers()).singleElement().satisfies(server ->
                assertThat(server.urls).containsExactly("stun:stun.example.org"));
    }

    @Test
    void emptyLegacyUriDoesNotAddAnInvalidServer() {
        RTMPAdaptor adaptor = new RTMPAdaptor("rtmp://localhost/live/test", null, 480);
        adaptor.setStunServerUri("", null, null,
                "[{\"urls\":\"turn:relay.example.org\",\"username\":\"user\",\"credential\":\"secret\"}]");

        assertThat(adaptor.buildIceServers()).singleElement().satisfies(server -> {
            assertThat(server.urls).containsExactly("turn:relay.example.org");
            assertThat(server.username).isEqualTo("user");
            assertThat(server.password).isEqualTo("secret");
        });
    }
}
