package com.toeic.content.listening;

import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.listening.entrypoints.ListeningUploadFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

class ListeningUploadFilterTest {
    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded; charset=UTF-8", "multipart/form-data; boundary=fixture"})
    void uploadReachesDispatcherWithoutFormParametersOrBodyReads(String contentType) throws Exception {
        String path = "/context" + BASE + "/media/uploads/" + UUID.randomUUID() + "/content";
        var request = new MockHttpServletRequest("PUT", path) {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("A form parser opened the raw upload body");
            }

            @Override
            public Collection<Part> getParts() {
                throw new AssertionError("A multipart resolver tried to parse the raw upload");
            }
        };
        request.setContextPath("/context");
        request.setContentType(contentType);
        request.setContent("name=video".getBytes(StandardCharsets.UTF_8));
        var multipart = new StandardServletMultipartResolver();
        var servlet = new HttpServlet() {
            @Override
            protected void doPut(HttpServletRequest request, HttpServletResponse response) {
                if (multipart.isMultipart(request)) {
                    multipart.resolveMultipart(request);
                }
                assertThat(request.getContentType()).isEqualTo(MediaType.APPLICATION_OCTET_STREAM_VALUE);
                assertThat(request.getHeader(HttpHeaders.CONTENT_TYPE)).isEqualTo(contentType);
                assertThat(request.getParameterMap()).isEmpty();
                response.setStatus(204);
            }
        };
        var response = new MockHttpServletResponse();
        chain(servlet).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(204);
    }

    @Test
    void formContentStillParsesOnUnrelatedPutRoutes() throws Exception {
        var request = new MockHttpServletRequest("PUT", BASE + "/media/uploads/other");
        request.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        request.setContent("name=video".getBytes(StandardCharsets.UTF_8));
        var servlet = new HttpServlet() {
            @Override
            protected void doPut(HttpServletRequest request, HttpServletResponse response) {
                assertThat(request.getParameter("name")).isEqualTo("video");
                response.setStatus(204);
            }
        };
        var response = new MockHttpServletResponse();
        chain(servlet).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(204);
    }

    private static MockFilterChain chain(HttpServlet servlet) {
        Filter[] filters = {new OrderedFormContentFilter(), new ListeningUploadFilter()};
        AnnotationAwareOrderComparator.sort(filters);
        return new MockFilterChain(servlet, filters);
    }
}
