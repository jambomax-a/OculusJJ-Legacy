package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oculus.jj.config.AppPreferences;
import java.net.HttpURLConnection;
import java.net.URL;
import org.junit.jupiter.api.Test;

class WebServerServiceTest {

    @Test
    void wadoEndpointRespondsWithBadRequestWhenRequiredQueryParametersAreMissing() throws Exception {
        WebServerService service = WebServerService.getInstance();
        boolean oldHttps = AppPreferences.getBool("webserver.httpsEnabled", false);
        boolean oldIdentifiedOnly = AppPreferences.getBool("webserver.wadoIdentifiedOnly", true);
        boolean oldAuthentication = AppPreferences.getBool("webserver.requireAuth", false);
        boolean oldWadoEnabled = AppPreferences.isWADOEnabled();
        service.stop();
        try {
            AppPreferences.setBool("webserver.httpsEnabled", false);
            AppPreferences.setBool("webserver.wadoIdentifiedOnly", false);
            AppPreferences.setBool("webserver.requireAuth", false);
            AppPreferences.setWADOEnabled(true);
            int port = service.startForTest();
            HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/wado").openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("GET");

            assertEquals(400, conn.getResponseCode());
            conn.disconnect();
        } finally {
            service.stop();
            AppPreferences.setBool("webserver.httpsEnabled", oldHttps);
            AppPreferences.setBool("webserver.wadoIdentifiedOnly", oldIdentifiedOnly);
            AppPreferences.setBool("webserver.requireAuth", oldAuthentication);
            AppPreferences.setWADOEnabled(oldWadoEnabled);
        }
    }
}
