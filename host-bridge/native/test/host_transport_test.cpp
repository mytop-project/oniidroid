#include "../src/host_transport.h"

#include <cassert>
#include <cerrno>

int main() {
    int endpoints[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, endpoints) == 0);
    assert(hostbridge::takeConnectedUnixStream(endpoints[0]));
    assert(fcntl(endpoints[0], F_GETFD) & FD_CLOEXEC);
    const char sent = 'c';
    char received = 0;
    assert(write(endpoints[1], &sent, 1) == 1);
    assert(read(endpoints[0], &received, 1) == 1 && received == sent);
    close(endpoints[0]);
    close(endpoints[1]);

    assert(socketpair(AF_UNIX, SOCK_DGRAM, 0, endpoints) == 0);
    assert(!hostbridge::takeConnectedUnixStream(endpoints[0]));
    assert(fcntl(endpoints[0], F_GETFD) == -1 && errno == EBADF);
    close(endpoints[1]);

    assert(pipe(endpoints) == 0);
    assert(!hostbridge::takeConnectedUnixStream(endpoints[0]));
    assert(fcntl(endpoints[0], F_GETFD) == -1 && errno == EBADF);
    close(endpoints[1]);
    assert(!hostbridge::takeConnectedUnixStream(-1));
}
