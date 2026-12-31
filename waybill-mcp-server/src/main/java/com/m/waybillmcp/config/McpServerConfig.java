package com.m.waybillmcp.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.waybillmcp.service.SqlGuard;
import com.m.waybillmcp.tool.WaybillTools;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletSseServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;

@Configuration
public class McpServerConfig {

    /** MCP SDK 使用 Jackson 2；Boot 4 默认 Jackson 3，这里显式提供独立实例 */
    @Bean
    public ObjectMapper mcpObjectMapper() {
        return new ObjectMapper();
    }

    /** 全局查询超时 10s + 最大 200 行，兜住结构化查询与只读 SQL 两条路径 */
    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        JdbcTemplate template = new JdbcTemplate(dataSource);
        template.setQueryTimeout(10);
        template.setMaxRows(SqlGuard.MAX_LIMIT);
        return template;
    }

    @Bean
    public NamedParameterJdbcTemplate namedParameterJdbcTemplate(JdbcTemplate jdbcTemplate) {
        return new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    @Bean
    public HttpServletSseServerTransportProvider mcpTransportProvider(ObjectMapper mcpObjectMapper) {
        return new HttpServletSseServerTransportProvider(mcpObjectMapper, "/mcp/message", "/sse");
    }

    @Bean
    public ServletRegistrationBean<HttpServletSseServerTransportProvider> mcpServletRegistration(
            HttpServletSseServerTransportProvider mcpTransportProvider) {
        ServletRegistrationBean<HttpServletSseServerTransportProvider> registration =
                new ServletRegistrationBean<>(mcpTransportProvider, "/sse", "/mcp/message");
        registration.setAsyncSupported(true);   // SSE 长连接必需
        registration.setLoadOnStartup(1);
        return registration;
    }

    @Bean(destroyMethod = "close")
    public McpSyncServer mcpSyncServer(HttpServletSseServerTransportProvider mcpTransportProvider,
                                       WaybillTools waybillTools) {
        return McpServer.sync(mcpTransportProvider)
                .serverInfo("waybill-mcp-server", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(waybillTools.specifications())
                .build();
    }
}