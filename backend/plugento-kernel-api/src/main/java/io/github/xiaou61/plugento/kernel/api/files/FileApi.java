package io.github.xiaou61.plugento.kernel.api.files;

/** 上传文件与运行产出物的读写端口。 */
public interface FileApi {

    FileView upload(long workspaceId, String fileName, String mimeType, byte[] content);

    /** 下载文件：请求者是文件的会话成员（未绑定会话的上传件为同工作区成员），否则 404「文件不存在」。 */
    StoredFile download(long workspaceId, long userId, long fileId);
}
