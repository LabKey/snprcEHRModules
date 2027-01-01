/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.labkey.snprc_ehr.notification;

import com.sun.net.httpserver.HttpServer;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.internet.MimeMessage;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.security.permissions.AbstractContainerScopingTest;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

public class SSRSNotificationTestCase extends AbstractContainerScopingTest
{
    private static final String TEXT = "Please see attached report.";

    @Test
    public void testMessage() throws Exception
    {
        // Its properties are deleted with it
        Container c = createContainer("SSRS");
        SampleSSRSNotification notification = new SampleSSRSNotification();
        assertEquals(TEXT, String.valueOf(notification.getHtmlBody(c, getAdmin())));

        // The missing configuration is logged as an error, which the test harness would report as a server error
        Level previousLevel = LogManager.getLogger(AbstractSSRSNotification.class).getLevel();
        Configurator.setLevel(AbstractSSRSNotification.class, Level.OFF);
        try
        {
            assertNull("Not configured", notification.createMessage(c, getAdmin()));
        }
        finally
        {
            Configurator.setLevel(AbstractSSRSNotification.class, previousLevel);
        }

        byte[] report = "%PDF-1.4 test".getBytes(StandardCharsets.US_ASCII);
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/reports", exchange -> {
            try (exchange)
            {
                query.set(exchange.getRequestURI().getRawQuery());
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().set("Content-Type", AbstractSSRSNotification.Format.PDF.getMimeType());
                exchange.sendResponseHeaders(200, report.length);
                exchange.getResponseBody().write(report);
            }
        });
        server.start();
        try
        {
            String host = server.getAddress().getAddress().getHostAddress();
            SSRSConfigManager.getInstance().setProperties(c, "ssrsUser", "ssrsPassword", "http://" + host + ":" + server.getAddress().getPort() + "/reports");
            MimeMessage message = notification.createMessage(c, getAdmin());
            assertNotNull(message);

            assertTrue(query.get(), query.get().startsWith("%2fbeta%2fLabkey_xml%2flabkey_xml&rs:Command=Render&rs:Format=PDF&"));
            assertEquals("Basic " + Base64.getEncoder().encodeToString("ssrsUser:ssrsPassword".getBytes(StandardCharsets.ISO_8859_1)), authorization.get());

            Multipart parts = (Multipart) message.getContent();
            assertEquals(2, parts.getCount());
            BodyPart html = parts.getBodyPart(0);
            assertTrue(html.getDataHandler().getContentType(), html.getDataHandler().getContentType().startsWith("text/html"));
            assertEquals(TEXT, html.getContent());

            BodyPart pdf = parts.getBodyPart(1);
            assertEquals(AbstractSSRSNotification.Format.PDF.getMimeType(), pdf.getDataHandler().getContentType());
            assertTrue(pdf.getFileName(), pdf.getFileName().startsWith("Daily") && pdf.getFileName().endsWith(".pdf"));
            assertArrayEquals(report, IOUtils.toByteArray(pdf.getInputStream()));
        }
        finally
        {
            server.stop(0);
        }
    }
}
