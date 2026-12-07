package com.ashu.distributed_codevora.workspace_service.mapper;

import com.ashu.distributed_codevora.common_lib.dto.FileNode;
import com.ashu.distributed_codevora.workspace_service.entity.ProjectFile;
import org.mapstruct.Mapper;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ProjectFileMapper {

    List<FileNode> toListOfFileNode(List<ProjectFile> projectFileList);
}
