// PKX110: give the kernel an opportunity to swap out idle WeChat mini-program pages.
// No process contents are read. Only private anonymous writable mappings are considered.
#define _GNU_SOURCE
#include <ctype.h>
#include <err.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/mman.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <unistd.h>

static unsigned long number(const char *s) {
    char *end;
    errno = 0;
    unsigned long x = strtoul(s, &end, 10);
    if (errno || !isdigit((unsigned char)*s) || *end) errx(1, "invalid numeric argument");
    return x;
}

static void verify(int uid, const char *name, unsigned long start) {
    struct stat st;
    if (stat(".", &st)) err(1, "stat proc");
    if (st.st_uid != (uid_t)uid) errx(1, "process UID changed");
    char buf[2048];
    FILE *cmd = fopen("cmdline", "re");
    if (!cmd || !fgets(buf, sizeof buf, cmd)) err(1, "read cmdline");
    fclose(cmd);
    if (strcmp(buf, name)) errx(1, "process name changed");
    FILE *info = fopen("stat", "re");
    if (!info || !fgets(buf, sizeof buf, info)) err(1, "read stat");
    fclose(info);
    char *end = strrchr(buf, ')');
    if (!end) errx(1, "invalid proc stat");
    char *field = strtok(end + 1, " ");
    for (int i = 3; i < 22 && field; ++i) field = strtok(NULL, " ");
    if (!field || number(field) != start) errx(1, "process start time changed");
}

// process_madvise limits the sum of VMA lengths per request, even for a mostly
// unpopulated heap. Split individual VMAs as well as the vector. A 32 MiB
// ceiling also bounds each request while the owner checks for UI changes.
static size_t pageout(int fd, const struct iovec *areas, size_t count) {
    const size_t limit = 32u * 1024 * 1024;
    struct iovec batch[1024];
    size_t calls = 0, n = 0, bytes = 0;
    for (size_t i = 0; i < count; ++i) {
        uintptr_t addr = (uintptr_t)areas[i].iov_base;
        size_t remaining = areas[i].iov_len;
        while (remaining) {
            size_t chunk = remaining < limit - bytes ? remaining : limit - bytes;
            batch[n++] = (struct iovec){(void *)addr, chunk};
            addr += chunk;
            remaining -= chunk;
            bytes += chunk;
            if (bytes == limit || n == 1024 || (i + 1 == count && !remaining)) {
                ssize_t done = syscall(SYS_process_madvise, fd, batch, n, MADV_PAGEOUT, 0);
                if (done < 0) err(1, "MADV_PAGEOUT batch %zu", calls + 1);
                if ((size_t)done != bytes)
                    errx(1, "partial advice batch %zu %zd/%zu bytes", calls + 1, done, bytes);
                ++calls;
                bytes = 0;
                n = 0;
            }
        }
    }
    return calls;
}

int main(int argc, char **argv) {
    if (argc != 5) errx(1, "expected PID UID process-name start-ticks");
    unsigned long pid = number(argv[1]), uid = number(argv[2]), start = number(argv[4]);
    const char prefix[] = "com.tencent.mm:appbrand";
    const char *name = argv[3];
    if (pid < 2 || pid > INT_MAX || uid < 10000 || uid >= 20000 ||
        strncmp(name, prefix, sizeof prefix - 1) || !name[sizeof prefix - 1] ||
        strspn(name + sizeof prefix - 1, "0123456789") != strlen(name + sizeof prefix - 1))
        errx(1, "not a primary-user mini-program");
    int fd = syscall(SYS_pidfd_open, pid, 0);
    if (fd < 0) err(1, "pidfd_open");
    char path[48];
    snprintf(path, sizeof path, "/proc/%lu", pid);
    if (chdir(path)) err(1, "open proc");
    verify(uid, name, start);
    FILE *smaps = fopen("smaps", "re");
    if (!smaps) err(1, "open smaps");
    struct iovec pages[1024];
    size_t count = 0, dirty = 0;
    unsigned long lo = 0, hi = 0, inode, kb;
    bool candidate = false;
    char *line = NULL;
    size_t cap = 0;
    while (getline(&line, &cap, smaps) >= 0) {
        char perms[5];
        unsigned long from, to;
        int pos = 0;
        if (sscanf(line, "%lx-%lx %4s %*s %*s %lu %n", &from, &to, perms, &inode, &pos) == 4) {
            if (to <= from || !pos) errx(1, "invalid mapping");
            lo = from;
            hi = to;
            candidate = inode == 0 && !strcmp(perms, "rw-p") &&
                (!line[pos] || !strncmp(line + pos, "[anon:", 6));
        } else if (candidate && sscanf(line, "Private_Dirty: %lu kB", &kb) == 1) {
            if (kb >= 512) {
                if (count == 1024) errx(1, "too many mappings");
                pages[count++] = (struct iovec){(void *)lo, hi - lo};
                dirty += kb;
            }
            candidate = false;
        }
    }
    if (!feof(smaps) || ferror(smaps)) err(1, "read smaps");
    free(line);
    fclose(smaps);
    // Wait for a fresh AMS check after scanning. EOF on daemon death cancels the request.
    if (putchar('!') == EOF || fflush(stdout) != 0) err(1, "ready");
    if (getchar() != 'Y') errx(1, "no foreground clearance");
    verify(uid, name, start);
    bool submit = dirty >= 32 * 1024;
    size_t calls = submit ? pageout(fd, pages, count) : 0;
    close(fd);
    printf("pid=%lu mappings=%zu privateDirtyKiB=%zu advice=%s batches=%zu\n",
           pid, count, dirty, submit ? "submitted" : "below_threshold", calls);
    return 0;
}
