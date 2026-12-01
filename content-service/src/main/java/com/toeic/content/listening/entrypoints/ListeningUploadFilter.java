package com.toeic.content.listening.entrypoints;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

@Component
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class ListeningUploadFilter extends OncePerRequestFilter implements Ordered {
    private static final PathPattern UPLOAD_PATH = PathPatternParser.defaultInstance.parse(
            ListeningController.BASE + ListeningController.UPLOAD_CONTENT_PATH);
    private static final PathPattern EXERCISES_PATH = PathPatternParser.defaultInstance.parse(
            ListeningController.BASE + ExerciseController.EXERCISES_PATH);

    @Override
    public int getOrder() {
        return OrderedFormContentFilter.DEFAULT_ORDER - 1;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"PUT".equals(request.getMethod()) || !isFormContent(request.getContentType())) {
            return true;
        }
        var path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
        return !UPLOAD_PATH.matches(path) && !EXERCISES_PATH.matches(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Prevent form parsing before authentication and the controller's state or ownership checks.
        // The original Content-Type header remains available to the controller.
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public String getContentType() {
                return MediaType.APPLICATION_OCTET_STREAM_VALUE;
            }
        }, response);
    }

    static boolean isFormContent(String contentType) {
        if (contentType == null) {
            return false;
        }
        int parameters = contentType.indexOf(';');
        String type = (parameters < 0 ? contentType : contentType.substring(0, parameters))
                .strip().toLowerCase(Locale.ROOT);
        return type.startsWith("multipart/") || type.equals(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
    }
}
