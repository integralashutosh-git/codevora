package com.ashu.distributed_codevora.workspace_service.service.impl;

import com.ashu.distributed_codevora.common_lib.dto.FileNode;
import com.ashu.distributed_codevora.common_lib.dto.FileTreeDto;
import com.ashu.distributed_codevora.common_lib.error.ResourceNotFoundException;
import com.ashu.distributed_codevora.common_lib.error.BadRequestException;
import com.ashu.distributed_codevora.workspace_service.entity.Project;
import com.ashu.distributed_codevora.workspace_service.entity.ProjectFile;
import com.ashu.distributed_codevora.workspace_service.mapper.ProjectFileMapper;
import com.ashu.distributed_codevora.workspace_service.repository.ProjectFileRepository;
import com.ashu.distributed_codevora.workspace_service.repository.ProjectRepository;
import com.ashu.distributed_codevora.workspace_service.service.ProjectFileService;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class ProjectFileServiceImpl implements ProjectFileService {

    private final ProjectRepository projectRepository;
    private final ProjectFileRepository projectFileRepository;
    private final MinioClient minioClient;
    private final ProjectFileMapper projectFileMapper;

    @Value("${minio.project-bucket}")
    private String projectBucket;



    @Override
    @PreAuthorize("@security.canViewProject(#projectId)")
    public FileTreeDto getFileTree(Long projectId) {
        List<ProjectFile> projectFileList = projectFileRepository.findByProjectId(projectId);
        List<FileNode> projectFileNodes = projectFileMapper.toListOfFileNode(projectFileList);
        return new FileTreeDto(projectFileNodes);
    }

    @Override
    @PreAuthorize("@security.canViewProject(#projectId)")
    public String getFileContent(Long projectId, String path) {
        String cleanPath = projectPath(path);
        try (InputStream is = openFile(projectId, cleanPath)) {

            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("Failed to read file: {}/{}", projectId, path, e);
            throw new RuntimeException("Failed to read file content", e);
        }
    }

    private InputStream openFile(Long projectId, String path) throws Exception {
        return minioClient.getObject(GetObjectArgs.builder()
                .bucket(projectBucket).object(projectId + "/" + path).build());
    }

    @Override
    @PreAuthorize("@security.canViewProject(#projectId)")
    public void writeZip(Long projectId, OutputStream output) {
        List<ProjectFile> files = projectFileRepository.findByProjectId(projectId);
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (ProjectFile file : files) {
                String path = projectPath(file.getPath());
                try (InputStream input = openFile(projectId, path)) {
                    zip.putNextEntry(new ZipEntry(path));
                    input.transferTo(zip);
                    zip.closeEntry();
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to download project " + projectId, e);
        }
    }

    private String projectPath(String path) {
        if (path == null) throw new BadRequestException("Missing project file path");
        String relative = path.startsWith("/") ? path.substring(1) : path;
        if (relative.contains("\\") || relative.contains(":") || relative.indexOf(0) >= 0) {
            throw new BadRequestException("Invalid project file path");
        }
        for (String segment : relative.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new BadRequestException("Invalid project file path");
            }
        }
        return relative;
    }

    @Override
    @Transactional
    public void saveFile(Long projectId, String path, String content) {
        Project project = projectRepository.findById(projectId).orElseThrow(
                () -> new ResourceNotFoundException("Project", projectId.toString())
        );

        String cleanPath = projectPath(path);
        String objectKey = projectId + "/" + cleanPath;

        try {
            byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);
            InputStream inputStream = new ByteArrayInputStream(contentBytes);
            // saving the file content
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(projectBucket)
                            .object(objectKey)
                            .stream(inputStream, contentBytes.length, -1)
                            .contentType(determineContentType(path))
                            .build());

            // Saving the metaData
            ProjectFile file = projectFileRepository.findByProjectIdAndPath(projectId, cleanPath)
                    .orElseGet(() -> ProjectFile.builder()
                            .project(project)
                            .path(cleanPath)
                            .minioObjectKey(objectKey) // Use the key we generated
                            .createdAt(Instant.now())
                            .build());

            file.setUpdatedAt(Instant.now());
            projectFileRepository.save(file);
            log.info("Saved file: {}", objectKey);
        } catch (Exception e) {
            log.error("Failed to save file {}/{}", projectId, cleanPath, e);
            throw new RuntimeException("File save failed", e);
        }

    }

    private String determineContentType(String path) {
        String type = URLConnection.guessContentTypeFromName(path);
        if (type != null) return type;
        if (path.endsWith(".jsx") || path.endsWith(".ts") || path.endsWith(".tsx")) return "text/javascript";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".css")) return "text/css";

        return "text/plain";
    }
}
