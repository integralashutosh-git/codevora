package com.ashu.distributed_codevora.workspace_service.service;


import com.ashu.distributed_codevora.common_lib.dto.FileTreeDto;
import java.io.OutputStream;

public interface ProjectFileService {
    FileTreeDto getFileTree(Long projectId);

    String getFileContent(Long projectId, String path);

    void writeZip(Long projectId, OutputStream output);

    void saveFile(Long projectId, String filePath, String fileContent);
}
