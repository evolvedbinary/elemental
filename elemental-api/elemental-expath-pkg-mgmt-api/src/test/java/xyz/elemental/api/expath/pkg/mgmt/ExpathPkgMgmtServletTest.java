package xyz.elemental.api.expath.pkg.mgmt;

import org.apache.http.HttpEntity;
import org.apache.http.HttpResponse;
import org.apache.http.HttpStatus;
import org.apache.http.client.fluent.Request;
import org.apache.http.util.EntityUtils;
import org.exist.test.ExistWebServer;
import org.exist.util.io.InputStreamUtil;
import org.junit.ClassRule;
import org.junit.Test;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.builder.Input;
import org.xmlunit.diff.Diff;

import javax.xml.transform.Source;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class ExpathPkgMgmtServletTest {

    @ClassRule
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, false, true);

    private static String getPackageUri() {
        return "http://localhost:" + existWebServer.getPort() + "/expath/package";
    }

    @Test
    public void packageQueryXml() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri())
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/xml; charset=UTF-8", contentType);
        final String responseBody = readResponse(response.getEntity());

        final Source expectedSource = Input.from(
                "<package-list xmlns=\"http://ns.elemental.xyz/expath/pkg-api\" spec=\"1.0.0\">" +
                        "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://www.functx.com\" abbrev=\"functx\" version=\"1.0.1\" spec=\"1.0\"/>" +
                        "</package-list>").build();
        final Source actualSource = Input.from(responseBody).build();
        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .ignoreWhitespace()
                .checkForSimilar()
                .build();

        assertFalse(diff.toString(), diff.hasDifferences());
    }

    @Test
    public void packageQueryJson() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri())
                .setHeader("Accept", "application/json")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/json; charset=utf-8", contentType);
        final String responseBody = EntityUtils.toString(response.getEntity(), "utf-8");

        assertEquals("{\"spec\":\"1.0.0\",\"packages\":[{\"name\":\"http://www.functx.com\",\"abbrev\":\"functx\",\"version\":\"1.0.1\",\"spec\":\"1.0\"}]}", responseBody);
    }

    private String readResponse(final HttpEntity response) throws IOException {
        try (final InputStream is = response.getContent()) {
           return InputStreamUtil.readString(is, UTF_8);
        }
    }


    @Test
    public void packageQueryXmlMedium() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "?detail=medium")
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/xml; charset=UTF-8", contentType);
        final String responseBody = readResponse(response.getEntity());

        final Source expectedSource = Input.from(
                "<package-list xmlns=\"http://ns.elemental.xyz/expath/pkg-api\" spec=\"1.0.0\">" +
                        "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://www.functx.com\" abbrev=\"functx\" version=\"1.0.1\" spec=\"1.0\">" +
                        "<title>FunctX library</title>" +
                        "</package>" +
                        "</package-list>").build();
        final Source actualSource = Input.from(responseBody).build();
        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .ignoreWhitespace()
                .checkForSimilar()
                .build();

        assertFalse(diff.toString(), diff.hasDifferences());
    }

    @Test
    public void packageQueryXmlFull() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "?detail=full")
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/xml; charset=UTF-8", contentType);
        final String responseBody = readResponse(response.getEntity());

        final Source expectedSource = Input.from(
                "<package-list xmlns=\"http://ns.elemental.xyz/expath/pkg-api\" spec=\"1.0.0\">" +
                        "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://www.functx.com\" abbrev=\"functx\" version=\"1.0.1\" spec=\"1.0\">" +
                        "<title>FunctX library</title>" +
                        "</package>" +
                        "</package-list>").build();
        final Source actualSource = Input.from(responseBody).build();
        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .ignoreWhitespace()
                .checkForSimilar()
                .build();

        assertFalse(diff.toString(), diff.hasDifferences());
    }


    @Test
    public void packageQueryJsonMedium() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "?detail=medium")
                .setHeader("Accept", "application/json")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/json; charset=utf-8", contentType);
        final String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");

        assertEquals("{\"spec\":\"1.0.0\",\"packages\":[{\"name\":\"http://www.functx.com\",\"abbrev\":\"functx\",\"version\":\"1.0.1\",\"spec\":\"1.0\",\"title\":\"FunctX library\"}]}", responseBody);
    }

    @Test
    public void packageQueryJsonFull() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "?detail=full")
                .setHeader("Accept", "application/json")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/json; charset=utf-8", contentType);
        final String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");

        assertEquals("{\"spec\":\"1.0.0\",\"packages\":[{\"name\":\"http://www.functx.com\",\"abbrev\":\"functx\",\"version\":\"1.0.1\",\"spec\":\"1.0\",\"title\":\"FunctX library\"}]}", responseBody);
    }

    @Test
    public void packageMetadataXml() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/functx")
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/xml; charset=UTF-8", contentType);
        final String responseBody = readResponse(response.getEntity());

        final Source expectedSource = Input.from(
                "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://www.functx.com\" abbrev=\"functx\" version=\"1.0.1\" spec=\"1.0\"/>").build();
        final Source actualSource = Input.from(responseBody).build();
        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .ignoreWhitespace()
                .checkForSimilar()
                .build();

        assertFalse(diff.toString(), diff.hasDifferences());
    }

    @Test
    public void packageMetadataJson() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/functx")
                .setHeader("Accept", "application/json")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/json; charset=utf-8", contentType);
        final String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");

        assertEquals("{\"name\":\"http://www.functx.com\",\"abbrev\":\"functx\",\"version\":\"1.0.1\",\"spec\":\"1.0\"}", responseBody);
    }

    @Test
    public void packageMetadataNotFound() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/does-not-exist")
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_NOT_FOUND, resultStatusCode);
    }


    @Test
    public void packageMetadataXmlMedium() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/functx?detail=medium")
                .setHeader("Accept", "application/xml")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/xml; charset=UTF-8", contentType);
        final String responseBody = readResponse(response.getEntity());

        final Source expectedSource = Input.from(
                "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://www.functx.com\" abbrev=\"functx\" version=\"1.0.1\" spec=\"1.0\">" +
                        "<title>FunctX library</title>" +
                        "</package>").build();
        final Source actualSource = Input.from(responseBody).build();
        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .ignoreWhitespace()
                .checkForSimilar()
                .build();

        assertFalse(diff.toString(), diff.hasDifferences());
    }

    @Test
    public void packageMetadataJsonMedium() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/functx?detail=medium")
                .setHeader("Accept", "application/json")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
        final String contentType = response.getEntity().getContentType().getValue();
        assertEquals("application/json; charset=utf-8", contentType);
        final String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");

        assertEquals("{\"name\":\"http://www.functx.com\",\"abbrev\":\"functx\",\"version\":\"1.0.1\",\"spec\":\"1.0\",\"title\":\"FunctX library\"}", responseBody);
    }


    @Test
    public void packageQueryNotAcceptable() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri())
                .setHeader("Accept", "text/plain")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_NOT_ACCEPTABLE, resultStatusCode);
    }

    @Test
    public void packageMetadataNotAcceptable() throws IOException {
        final HttpResponse response = Request.Get(getPackageUri() + "/functx")
                .setHeader("Accept", "text/plain")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_NOT_ACCEPTABLE, resultStatusCode);
    }

    @Test
    public void packageHead() throws IOException {
        final HttpResponse response = Request.Head(getPackageUri() + "/functx")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_OK, resultStatusCode);
    }

    @Test
    public void packageHeadNotFound() throws IOException {
        final HttpResponse response = Request.Head(getPackageUri() + "/does-not-exist")
                .execute()
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_NOT_FOUND, resultStatusCode);
    }
}