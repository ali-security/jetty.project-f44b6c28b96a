//
// ========================================================================
// Copyright (c) 1995 Mort Bay Consulting Pty Ltd and others.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License v. 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
// which is available at https://www.apache.org/licenses/LICENSE-2.0.
//
// SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
// ========================================================================
//

package org.eclipse.jetty.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.http.HttpCompliance;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.HttpTester;
import org.eclipse.jetty.server.LocalConnector.LocalEndPoint;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.util.IO;
import org.eclipse.jetty.util.component.LifeCycle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

public class ChunkSizeExtensionTest
{
    private Server _server;
    private LocalConnector _connector;
    private ContentHandler _handler;

    /**
     * Reads the whole request content and echoes it back.
     * <p>
     * The request is dispatched once its headers are parsed, so a chunked content
     * that is rejected by the parser is reported to the application as an
     * "Early EOF" read failure, which this handler turns into a 400 response.
     */
    public static class ContentHandler extends AbstractHandler
    {
        private final List<String> _uris = new CopyOnWriteArrayList<>();
        private final List<Object> _violations = new CopyOnWriteArrayList<>();

        @Override
        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response) throws IOException
        {
            baseRequest.setHandled(true);
            _uris.add(request.getRequestURI());
            Object violations = request.getAttribute(HttpCompliance.VIOLATIONS_ATTR);
            if (violations != null)
                _violations.add(violations);

            String content;
            try
            {
                content = IO.toString(request.getInputStream(), StandardCharsets.ISO_8859_1);
            }
            catch (IOException x)
            {
                response.setStatus(HttpStatus.BAD_REQUEST_400);
                response.setContentType("text/plain");
                response.getWriter().print("failure=" + x);
                return;
            }

            response.setStatus(HttpStatus.OK_200);
            response.setContentType("text/plain");
            response.getWriter().print("content=" + content);
        }

        public List<String> getURIs()
        {
            return _uris;
        }

        public List<Object> getViolations()
        {
            return _violations;
        }
    }

    @BeforeEach
    public void start() throws Exception
    {
        _server = new Server();
        HttpConnectionFactory httpConnectionFactory = new HttpConnectionFactory();
        httpConnectionFactory.setRecordHttpComplianceViolations(true);
        _connector = new LocalConnector(_server, httpConnectionFactory);
        _server.addConnector(_connector);
        _handler = new ContentHandler();
        _server.setHandler(_handler);
        _server.start();
    }

    @AfterEach
    public void dispose() throws Exception
    {
        LifeCycle.stop(_server);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionNoValue(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "10$W;$Wext\r\n" +
            "0123456789ABCDEF\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123456789ABCDEF"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionWithValue(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1$W;$Wext$W=$Wval\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=X"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionWithQuotedValue(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1$W;$Wext$W=$W\"val\"\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=X"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsNoValues(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W;$Wext2\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");

        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsWithValues(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W=$W1$W;$Wext2$W=$W2\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");

        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsWithQuotes(boolean bws) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W=$W\"1\"$W;$Wext2$W=$W\"2\"\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n").replace("$W", bws ? "\t" : "");

        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123"));
        assertThat(_handler.getViolations(), empty());
    }

    @Test
    public void testEmptyExtension() throws Exception
    {
        // Cannot legally have an empty extension block after the ';' character.
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a;\r\n" +
            "0123456789\r\n" +
            "0\r\n" +
            "\r\n";

        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertThat(response.getContent(), containsString("Early EOF"));
        assertThat(response.getContent(), not(containsString("0123456789")));
        assertThat(_handler.getViolations(), empty());
    }

    @Test
    public void testQuotesWithinQuotes() throws Exception
    {
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1;a=\"\\\"val\\\"\"\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n";
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=X"));
        assertThat(_handler.getViolations(), empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testTerminalChunkWithExtension(boolean quoted) throws Exception
    {
        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext=$Q1$Q\r\n" +
            "\r\n").replace("$Q", quoted ? "\"" : "");
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123456789"));
        assertThat(_handler.getViolations(), empty());
    }

    @Test
    public void testTerminalChunkWithExtensionNoValue() throws Exception
    {
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext\r\n" +
            "\r\n";
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123456789"));
        assertThat(_handler.getViolations(), empty());
    }

    @Test
    public void testTerminalChunkWithExtensionWithTrailers() throws Exception
    {
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext\r\n" +
            "Trailer: value\r\n" +
            "\r\n";
        HttpTester.Response response = HttpTester.parseResponse(_connector.getResponse(request));
        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(response.getContent(), equalTo("content=0123456789"));
        assertThat(_handler.getViolations(), empty());
    }

    public static Stream<String> smugglingChunkSizeLines()
    {
        return Stream.of(
            "2;ext=\"\r\n", // CRLF within a quoted chunk extension value
            "2;ext=\"v\\\r\n", // escaped CRLF within a quoted chunk extension value
            "2;\r\n", // empty chunk extension
            "2;e@t\r\n", // non token character in chunk extension
            "2;ext=\"v\"x\r\n", // garbage after quoted chunk extension value
            "2 x\r\n" // garbage after chunk size
        );
    }

    @ParameterizedTest
    @MethodSource("smugglingChunkSizeLines")
    public void testBadChunkSizeLineDoesNotSmuggleRequest(String chunkSizeLine) throws Exception
    {
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            chunkSizeLine +
            "XX\r\n" +
            "0\r\n" +
            "\r\n" +
            "GET /smuggled HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "\r\n";

        LocalEndPoint endPoint = _connector.executeRequest(request);
        endPoint.waitUntilClosedOrIdleFor(1, TimeUnit.SECONDS);
        String output = endPoint.takeOutputString();

        HttpTester.Response response = HttpTester.parseResponse(output);
        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertThat(response.getContent(), containsString("Early EOF"));
        assertThat(response.getContent(), not(containsString("XX")));
        assertThat(_handler.getURIs(), contains("/"));
        assertThat(output, not(containsString("/smuggled")));
    }

    @Test
    public void testChunkDataNotTerminatedByCRLFDoesNotSmuggleRequest() throws Exception
    {
        // The chunk data must be followed by CRLF, the next chunk size must not be read from it.
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "2\r\n" +
            "XX0\r\n" +
            "\r\n" +
            "GET /smuggled HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "\r\n";

        LocalEndPoint endPoint = _connector.executeRequest(request);
        endPoint.waitUntilClosedOrIdleFor(1, TimeUnit.SECONDS);
        String output = endPoint.takeOutputString();

        HttpTester.Response response = HttpTester.parseResponse(output);
        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertThat(response.getContent(), containsString("Early EOF"));
        assertThat(_handler.getURIs(), contains("/"));
        assertThat(output, not(containsString("/smuggled")));
    }

    public static Stream<String> lfTerminatedChunkedContent()
    {
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < 0x3D; i++)
        {
            data.append('A');
        }
        return Stream.of(
            "3D;!\n" + data + "\r\n0\r\n\r\n", // LF terminated chunk extension
            "2\nXX\r\n0\r\n\r\n", // LF terminated chunk size
            "2;ext=val\nXX\r\n0\r\n\r\n", // LF terminated chunk extension value
            "2;ext=\"val\"\nXX\r\n0\r\n\r\n", // LF terminated quoted chunk extension value
            "2\r\nXX\n0\r\n\r\n", // LF terminated chunk data
            "2\r\nXX\r\n0\n\r\n", // LF terminated last chunk
            "2\r\nXX\r\n0\r\nTrailer: value\n\r\n", // LF terminated trailer field
            "2\r\nXX\r\n0\r\n\n" // LF terminated trailer section
        );
    }

    @ParameterizedTest
    @MethodSource("lfTerminatedChunkedContent")
    public void testLFTerminatedChunkDoesNotSmuggleRequest(String content) throws Exception
    {
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            content +
            "GET /smuggled HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "\r\n";

        LocalEndPoint endPoint = _connector.executeRequest(request);
        endPoint.waitUntilClosedOrIdleFor(1, TimeUnit.SECONDS);
        String output = endPoint.takeOutputString();

        HttpTester.Response response = HttpTester.parseResponse(output);
        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertThat(response.getContent(), containsString("Early EOF"));
        assertThat(_handler.getURIs(), contains("/"));
        assertThat(output, not(containsString("/smuggled")));
    }
}
