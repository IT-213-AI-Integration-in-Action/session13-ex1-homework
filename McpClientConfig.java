package com.rikkei.logistics.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.stdio.StdioClientTransport;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.ArrayList;

@Configuration
public class McpClientConfig {

    private final List<McpSyncClient> activeClients = new ArrayList<>();

    @Bean
    public McpSyncClient postgresMcpClient() {
        // Cấu hình kết nối tới Postgres MCP Server trên Windows
        ServerParameters params = ServerParameters.builder("cmd.exe")
                .args("/c", "npx", "-y", "@modelcontextprotocol/server-postgres", "postgresql://localhost:5432/rikkei_logistics_db")
                .build();

        StdioClientTransport transport = new StdioClientTransport(params);
        
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(15))
                .build();
                
        client.initialize();
        activeClients.add(client);
        return client;
    }

    @Bean
    public McpSyncClient filesystemMcpClient() {
        // Chuẩn hóa đường dẫn Windows Path:
        // Chống lỗi thoát ký tự \ khi truyền đường dẫn, ta convert qua Path rồi dùng format thư mục /
        Path logPath = Paths.get("C:", "data", "logistics").toAbsolutePath();
        String normalizedPath = logPath.toString().replace("\\", "/");

        ServerParameters params = ServerParameters.builder("cmd.exe")
                .args("/c", "npx", "-y", "@modelcontextprotocol/server-filesystem", normalizedPath)
                .build();

        StdioClientTransport transport = new StdioClientTransport(params);

        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(15))
                .build();
                
        client.initialize();
        activeClients.add(client);
        return client;
    }
    
    // Graceful Shutdown Hook để dọn dẹp các tiến trình con
    @PreDestroy
    public void cleanup() {
        for (McpSyncClient client : activeClients) {
            try {
                // Đóng client nhẹ nhàng, gửi tín hiệu ngắt đến process Stdio
                client.closeGracefully();
            } catch (Exception e) {
                System.err.println("Lỗi khi đóng MCP Client: " + e.getMessage());
            }
        }
    }
}
