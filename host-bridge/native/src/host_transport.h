#pragma once

#include <fcntl.h>
#include <sys/socket.h>
#include <unistd.h>

namespace hostbridge {

// Validate the descriptor itself; do not reconnect to a public socket.
// The caller transfers ownership. Close on rejection; on success the caller
// passes it to libwayland, which takes ownership.
inline bool takeConnectedUnixStream(int fd) {
    if (fd < 0) return false;
    sockaddr_storage peer{};
    socklen_t peerSize = sizeof(peer);
    int type = 0;
    socklen_t typeSize = sizeof(type);
    const int flags = fcntl(fd, F_GETFD);
    if (flags < 0 || getsockopt(fd, SOL_SOCKET, SO_TYPE, &type, &typeSize) < 0 ||
        type != SOCK_STREAM || getpeername(fd, reinterpret_cast<sockaddr*>(&peer), &peerSize) < 0 ||
        peer.ss_family != AF_UNIX || fcntl(fd, F_SETFD, flags | FD_CLOEXEC) < 0) {
        close(fd);
        return false;
    }
    return true;
}

} // namespace hostbridge
