// Exercise the exact native batcher on sparse address ranges in this test process only.
#define main quiet_tasks_helper_main
#include "../native/mini_pageout.c"
#undef main
#include <sys/mman.h>
#include <assert.h>

int main(void) {
    int fd = syscall(SYS_pidfd_open, getpid(), 0);
    if (fd < 0) err(1, "self pidfd");
    const size_t lengths[] = {4096, 32u << 20, (32u << 20) + 4096, 2442100736UL};
    for (size_t i = 0; i < sizeof lengths / sizeof lengths[0]; ++i) {
        size_t size = lengths[i];
        char *base = mmap(NULL, size, PROT_READ | PROT_WRITE,
                          MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
        if (base == MAP_FAILED) err(1, "reserve");
        base[0] = 13;
        base[size-1] = 41;
        struct iovec areas[2] = {{base, 4096}, {base + 4096, size - 4096}};
        size_t count = pageout(fd, areas, size > 4096 ? 2 : 1);
        assert(count == (size + (32u << 20) - 1) / (32u << 20));
        assert(base[0] == 13 && base[size-1] == 41);
        printf("PASS self bytes=%zu batches=%zu sentinel-bytes=unchanged\n", size, count);
        if (munmap(base, size)) err(1, "unmap");
    }
    close(fd);
    return 0;
}
