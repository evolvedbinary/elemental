package xyz.elemental.api.expath.pkg.mgmt;

import org.apache.http.HttpHost;
import org.apache.http.HttpResponse;
import org.apache.http.HttpStatus;
import org.apache.http.client.fluent.Executor;
import org.apache.http.client.fluent.Request;
import org.apache.http.entity.ContentType;
import org.exist.test.ExistWebServer;
import org.exist.util.io.InputStreamUtil;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.exist.TestUtils.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ExpathPkgMgmtServletUninstallTest {

    @ClassRule
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, false, true);

    private static Executor adminExecutor = null;
    private static Executor guestExecutor = null;

    @BeforeClass
    public static void setupExecutors() {
        // make a new sender
        adminExecutor = Executor.newInstance()
                // login as admin
                .auth(new HttpHost("localhost", existWebServer.getPort()), ADMIN_DB_USER, ADMIN_DB_PWD)
                // send login straight away with every request
                .authPreemptive(new HttpHost("localhost", existWebServer.getPort()));
        guestExecutor = Executor.newInstance()
                .auth(new HttpHost("localhost", existWebServer.getPort()), GUEST_DB_USER, GUEST_DB_PWD)
                .authPreemptive(new HttpHost("localhost", existWebServer.getPort()));
    }

    private static String getPackageUri() {
        return "http://localhost:" + existWebServer.getPort() + "/expath/package";
    }

    @Test
    public void uninstallAndInstallPackage() throws IOException {

        final HttpResponse deleteResponse = adminExecutor.execute(Request.Delete(getPackageUri() + "/functx"))
                .returnResponse();
        final int deleteStatusCode = deleteResponse.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + deleteStatusCode, HttpStatus.SC_NO_CONTENT, deleteStatusCode);


        final HttpResponse headResponse = adminExecutor.execute(Request.Head(getPackageUri() + "/functx"))
                .returnResponse();
        final int headStatusCode = headResponse.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + headStatusCode, HttpStatus.SC_NOT_FOUND, headStatusCode);


        final byte[] xar;
        try (final InputStream is = ExpathPkgMgmtServletUninstallTest.class.getResourceAsStream("/functx/functx-1.0.1.xar")) {
            xar = InputStreamUtil.readAll(is);
        }
        final HttpResponse installResponse = adminExecutor.execute(Request.Post(getPackageUri())
                        .bodyByteArray(xar, ContentType.create("application/prs.expath.package+zip")))
                .returnResponse();
        final int installStatusCode = installResponse.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + installStatusCode, HttpStatus.SC_CREATED, installStatusCode);
        assertTrue(installResponse.getFirstHeader("Location").getValue().endsWith("/expath/package/functx"));


        final HttpResponse headResponse2 = adminExecutor.execute(Request.Head(getPackageUri() + "/functx"))
                .returnResponse();
        final int headStatusCode2 = headResponse2.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + headStatusCode2, HttpStatus.SC_OK, headStatusCode2);


        final HttpResponse reinstallResponse = adminExecutor.execute(Request.Post(getPackageUri())
                        .bodyByteArray(xar, ContentType.create("application/prs.expath.package+zip")))
                .returnResponse();
        final int reinstallStatusCode = reinstallResponse.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + reinstallStatusCode, HttpStatus.SC_OK, reinstallStatusCode);
        assertTrue(reinstallResponse.getFirstHeader("Location").getValue().endsWith("/expath/package/functx"));
        assertEquals("false", reinstallResponse.getFirstHeader("X-Replaced-Package").getValue());
    }

    @Test
    public void uninstallPackageNotFound() throws IOException {
        final HttpResponse response = adminExecutor.execute(Request.Delete(getPackageUri() + "/does-not-exist"))
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_NOT_FOUND, resultStatusCode);
    }

    @Test
    public void uninstallPackageNotDba() throws IOException {
        final HttpResponse response = guestExecutor.execute(Request.Delete(getPackageUri() + "/functx"))
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_UNAUTHORIZED, resultStatusCode);
    }

    @Test
    public void installPackageNotDba() throws IOException {
        final byte[] xar;
        try (final InputStream is = ExpathPkgMgmtServletUninstallTest.class.getResourceAsStream("/functx/functx-1.0.1.xar")) {
            xar = InputStreamUtil.readAll(is);
        }
        final HttpResponse response = guestExecutor.execute(Request.Post(getPackageUri())
                        .bodyByteArray(xar, ContentType.create("application/prs.expath.package+zip")))
                .returnResponse();
        final int resultStatusCode = response.getStatusLine().getStatusCode();
        assertEquals("Server returned response code: " + resultStatusCode, HttpStatus.SC_UNAUTHORIZED, resultStatusCode);
    }
}
