package org.red5.server.tomcat;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import org.apache.catalina.Container;
import org.apache.catalina.Context;
import org.apache.catalina.Engine;
import org.apache.catalina.Host;
import org.apache.catalina.Loader;
import org.apache.catalina.Server;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.core.StandardHost;
import org.apache.tomcat.util.scan.StandardJarScanner;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import io.antmedia.cluster.IClusterNotifier;
import io.antmedia.security.AcmeChallengeValve;
import io.antmedia.test.UnitTestBase;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.web.context.ServletContextAware;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.Mockito.*;

public class TomcatLoaderTest extends UnitTestBase<TomcatLoader> {

    private static final Object UNSET = new Object();

    @Test
    public void testEmbeddedTomcatDeniesDirectJspRequests(@TempDir Path tempDir) throws Exception {
        Path docBase = Files.createDirectories(tempDir.resolve("app"));
        Files.writeString(docBase.resolve("shell.jsp"), "<% out.print(\"executed\"); %>");
        Files.writeString(docBase.resolve("index.html"), "static");

        EmbeddedTomcat tomcat = new EmbeddedTomcat();
        tomcat.setBaseDir(tempDir.toString());
        tomcat.setPort(0);
        tomcat.getConnector();
        Context ctx = tomcat.addWebapp(tomcat.getHost(), "", docBase.toString());
        ((StandardJarScanner) ctx.getJarScanner()).setScanClassPath(false);
        tomcat.start();
        try {
            HttpClient client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + tomcat.getConnector().getLocalPort();

            HttpResponse<String> jsp = client.send(HttpRequest.newBuilder(URI.create(base + "/shell.jsp")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(403, jsp.statusCode());
            assertFalse(jsp.body().contains("executed"));

            HttpResponse<String> html = client.send(HttpRequest.newBuilder(URI.create(base + "/index.html")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, html.statusCode());
            assertEquals("static", html.body());
        }
        finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }

    /**
     * This Test checks handling of parse exception while creation
     * Previously if there is a parse exception while creating tomcat, it was not handled
     * and it cannot create any application after that exception
     */
    @Test
    public void testHandleParseException() {
        TomcatLoader tomcatLoader = spy(new TomcatLoader());
        Host host = mock(Host.class);
        when(host.getName()).thenReturn("localhost");

        Context context = mock(Context.class);
        try {
            doReturn(context).when(tomcatLoader).addContext(any(), any());
        } catch (ServletException e) {
            throw new RuntimeException(e);
        }

        ServletContext servletContext = mock(ServletContext.class);
        when(context.getServletContext()).thenReturn(servletContext);

        when(servletContext.getRealPath("/")).thenThrow(new IllegalStateException("Parse Exception"));

        tomcatLoader.setBaseHost(host);

        final ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();

        try {
            //normally it didn't return in the bug case
            assertFalse(tomcatLoader.startWebApplication("test"));
            assertEquals(originalClassLoader, Thread.currentThread().getContextClassLoader());
        } catch (ServletException e) {
            throw new RuntimeException(e);
        }
    }
    
    @Test
    public void testClusterNotifier() {
    	
        TomcatLoader tomcatLoader = spy(new TomcatLoader());

        assertNull(tomcatLoader.getClusterNotifier());
        
        IClusterNotifier clusterNotifier = mock(IClusterNotifier.class);
        tomcatLoader.setClusterNotifier(clusterNotifier);
        
        
        assertEquals(clusterNotifier, tomcatLoader.getClusterNotifier());
    	
    }
    
    @Test
    public void testGetValves() {
    	
        TomcatLoader tomcatLoader = spy(new TomcatLoader());

        assertTrue(tomcatLoader.getValves().isEmpty());
    	
    }

    @Test
    public void testStartWebApplicationPublishesContextAfterRefresh() throws Exception {
        RootContextProbe.rootContextDuringRefresh.set(UNSET);

        TomcatLoader tomcatLoader = spy(new TomcatLoader());
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.containsBean(anyString())).thenReturn(false);
        when(applicationContext.getDisplayName()).thenReturn("test-context");
        tomcatLoader.setApplicationContext(applicationContext);

        Host host = mock(Host.class);
        Context context = mock(Context.class);
        Loader loader = mock(Loader.class);
        ServletContext servletContext = mock(ServletContext.class);
        AtomicReference<Object> publishedContext = new AtomicReference<>();

        Path webappRoot = createSpringWebappRoot();
        Path contextXml = webappRoot.resolve("WEB-INF/red5-test.xml");

        when(host.findChild("/LiveApp")).thenReturn((Container) context);
        when(context.getServletContext()).thenReturn(servletContext);
        when(context.getLoader()).thenReturn(loader);
        when(loader.getDelegate()).thenReturn(false);
        when(loader.getClassLoader()).thenReturn(getClass().getClassLoader());
        when(servletContext.getContextPath()).thenReturn("/LiveApp");
        when(servletContext.getRealPath("/")).thenReturn(webappRoot.toString());
        when(servletContext.getInitParameter("contextConfigLocation")).thenReturn(contextXml.toUri().toString());
        when(servletContext.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        when(servletContext.getAttributeNames()).thenReturn(Collections.emptyEnumeration());
        when(servletContext.getServletContextName()).thenReturn("LiveApp");
        when(servletContext.getAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE))
                .thenAnswer(invocation -> publishedContext.get());
        doAnswer(invocation -> {
            publishedContext.set(invocation.getArgument(1));
            return null;
        }).when(servletContext).setAttribute(eq(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE), any());

        tomcatLoader.setBaseHost(host);

        assertTrue(tomcatLoader.startWebApplication("LiveApp"));

        Awaitility.await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertNull(RootContextProbe.rootContextDuringRefresh.get()));
        Awaitility.await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertTrue(publishedContext.get() instanceof WebApplicationContext));
    }

    @Test
    public void testStartPublishesContextAfterRefresh() throws Exception {
        RootContextProbe.rootContextDuringRefresh.set(UNSET);

        TomcatLoader tomcatLoader = new TomcatLoader();
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.containsBean(anyString())).thenReturn(false);
        tomcatLoader.setApplicationContext(applicationContext);

        Path red5Root = Files.createTempDirectory("red5-root");
        Path webappRoot = createSpringWebappRoot();
        System.setProperty("red5.root", red5Root.toString());
        System.setProperty("red5.config_root", red5Root.toString());
        tomcatLoader.setWebappFolder(Files.createTempDirectory("tomcat-loader-empty-webapps").toString());
        tomcatLoader.setConnectors(Collections.emptyList());

        EmbeddedTomcat embeddedTomcat = mock(EmbeddedTomcat.class);
        Server server = mock(Server.class);
        Engine engine = mock(Engine.class);
        when(embeddedTomcat.getServer()).thenReturn(server);
        when(embeddedTomcat.getEngine()).thenReturn(engine);
        tomcatLoader.setEmbedded(embeddedTomcat);

        StandardHost host = mock(StandardHost.class);
        StandardContext context = mock(StandardContext.class);
        Loader loader = mock(Loader.class);
        ServletContext servletContext = mock(ServletContext.class);
        AtomicReference<Object> publishedContext = new AtomicReference<>();

        when(host.getName()).thenReturn("localhost");
        when(host.findChildren()).thenReturn(new Container[] { context });
        when(context.getName()).thenReturn("/LiveApp");
        when(context.getServletContext()).thenReturn(servletContext);
        when(context.getLoader()).thenReturn(loader);
        when(loader.getDelegate()).thenReturn(false);
        when(loader.getClassLoader()).thenReturn(getClass().getClassLoader());
        when(servletContext.getContextPath()).thenReturn("/LiveApp");
        when(servletContext.getRealPath("/")).thenReturn(webappRoot.toString());
        when(servletContext.getInitParameter("contextConfigLocation"))
                .thenReturn(webappRoot.resolve("WEB-INF/red5-test.xml").toUri().toString());
        when(servletContext.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        when(servletContext.getAttributeNames()).thenReturn(Collections.emptyEnumeration());
        when(servletContext.getServletContextName()).thenReturn("LiveApp");
        when(servletContext.getAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE))
                .thenAnswer(invocation -> publishedContext.get());
        doAnswer(invocation -> {
            publishedContext.set(invocation.getArgument(1));
            return null;
        }).when(servletContext).setAttribute(eq(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE), any());

        tomcatLoader.setBaseHost(host);

        tomcatLoader.start();

        // answers Let's Encrypt on the http port for servers that forward port 80 there
        verify(host).addValve(any(AcmeChallengeValve.class));
        Awaitility.await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertNull(RootContextProbe.rootContextDuringRefresh.get()));
        Awaitility.await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertTrue(publishedContext.get() instanceof WebApplicationContext));
    }

    private Path createSpringWebappRoot() throws Exception {
        Path webappsRoot = Files.createTempDirectory("tomcat-loader-webapps");
        Path webappRoot = Files.createDirectories(webappsRoot.resolve("LiveApp"));
        Path webInf = Files.createDirectories(webappRoot.resolve("WEB-INF"));
        Path contextXml = webInf.resolve("red5-test.xml");
        Files.writeString(contextXml, """
                <?xml version="1.0" encoding="UTF-8"?>
                <beans xmlns="http://www.springframework.org/schema/beans"
                       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                       xsi:schemaLocation="http://www.springframework.org/schema/beans https://www.springframework.org/schema/beans/spring-beans.xsd">
                    <bean class="org.red5.server.tomcat.TomcatLoaderTest$RootContextProbe" />
                </beans>
                """, StandardCharsets.UTF_8);
        return webappRoot;
    }

    public static class RootContextProbe implements ServletContextAware, InitializingBean {

        private static final AtomicReference<Object> rootContextDuringRefresh = new AtomicReference<>(UNSET);

        private ServletContext servletContext;

        @Override
        public void setServletContext(ServletContext servletContext) {
            this.servletContext = servletContext;
        }

        @Override
        public void afterPropertiesSet() {
            rootContextDuringRefresh.set(
                    servletContext.getAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE));
        }
    }
}
