#!/usr/bin/env python3
"""Patch the pinned PRoot sources for Android ARM EABI seccomp compatibility."""

from __future__ import annotations

import sys
from pathlib import Path


def patch_once(path: Path, edits: list[tuple[str, str]]) -> None:
    source = path.read_text(encoding="utf-8")
    original = source
    for old, new in edits:
        if new in source:
            continue
        matches = source.count(old)
        if matches != 1:
            raise SystemExit(
                f"{path}: expected one patch anchor, found {matches}: {old!r}"
            )
        source = source.replace(old, new, 1)
    if source != original:
        path.write_text(source, encoding="utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch-proot-arm32-syscalls.py <oonid-pr-root>")
    root = Path(sys.argv[1])
    source = root / "src/proot/src"

    # Android 9 relocates this ET_DYN loader at exec time. Its entry is a
    # relative offset (0x4000), not a fixed virtual address. Keep the build's
    # diagnostic/load-address macro in sync with the linker script.
    patch_once(
        source / "arch.h",
        [
            (
                "#define LOADER_ADDRESS 0x20000000",
                "#define LOADER_ADDRESS 0x00004000",
            )
        ],
    )

    patch_once(
        source / "syscall/sysnums.list",
        [
            (
                "SYSNUM(fchmodat)\nSYSNUM(fchown)",
                "SYSNUM(fchmodat)\nSYSNUM(fchmodat2)\nSYSNUM(fchown)",
            )
        ],
    )

    patch_once(
        source / "syscall/sysnums-arm.h",
        [
            (
                "\t[ 439 ] = PR_faccessat2,\n\t[ 435 ] = PR_clone3,",
                "\t[ 435 ] = PR_clone3,\n\t[ 439 ] = PR_faccessat2,\n\t[ 452 ] = PR_fchmodat2,",
            )
        ],
    )

    patch_once(
        source / "syscall/sysnums-arm64.h",
        [
            (
                "\t[ 439 ] = PR_faccessat2,\n\t[ 440 ] = PR_process_madvise,",
                "\t[ 439 ] = PR_faccessat2,\n\t[ 440 ] = PR_process_madvise,\n\t[ 452 ] = PR_fchmodat2,",
            )
        ],
    )

    patch_once(
        source / "syscall/enter.c",
        [
            (
                "\tcase PR_fchmodat:\n\tcase PR_faccessat:",
                "\tcase PR_fchmodat2: {\n"
                "\t\tword_t flags = peek_reg(tracee, CURRENT, SYSARG_4);\n"
                "\t\tdirfd = peek_reg(tracee, CURRENT, SYSARG_1);\n"
                "\t\tstatus = get_sysarg_path(tracee, path, SYSARG_2);\n"
                "\t\tif (status < 0) break;\n"
                "\t\t/* AT_EMPTY_PATH acts on dirfd itself, not on a pathname.\n"
                "\t\t * Leave the empty string untouched so the kernel or the\n"
                "\t\t * seccomp fallback can apply the descriptor semantics. */\n"
                "\t\tif ((flags & AT_EMPTY_PATH) != 0 && path[0] == '\\0') break;\n"
                "\t\tstatus = translate_path2(tracee, dirfd, path, SYSARG_2,\n"
                "\t\t\t(flags & AT_SYMLINK_NOFOLLOW) ? SYMLINK : REGULAR);\n"
                "\t\tbreak;\n"
                "\t}\n"
                "\n"
                "\tcase PR_fchmodat:\n\tcase PR_faccessat:",
            )
        ],
    )

    patch_once(
        source / "tracee/seccomp.c",
        [
            (
                "#if defined(ARCH_ARM64)\n#define SYSNUM_RSEQ 293\n#endif",
                "#if defined(ARCH_ARM64)\n#define SYSNUM_RSEQ 293\n#elif defined(ARCH_ARM_EABI)\n#define SYSNUM_RSEQ 398\n#endif",
            ),
            (
                "#if defined(ARCH_ARM64)\n\t\tif (get_abi(tracee) == ABI_DEFAULT && kernel_num == SYSNUM_RSEQ) {",
                "#if defined(ARCH_ARM64) || defined(ARCH_ARM_EABI)\n\t\tif (get_abi(tracee) == ABI_DEFAULT && kernel_num == SYSNUM_RSEQ) {",
            ),
            (
                "\tcase PR_set_robust_list:\n\t\tset_result_after_seccomp(tracee, -ENOSYS);",
                "\tcase PR_fchmodat2: {\n"
                "\t\tword_t flags = peek_reg(tracee, ORIGINAL, SYSARG_4);\n"
                "\t\tif (flags == AT_EMPTY_PATH) {\n"
                "\t\t\tchar path_first_byte = 1;\n"
                "\t\t\tret = read_data(tracee, &path_first_byte,\n"
                "\t\t\t\tpeek_reg(tracee, ORIGINAL, SYSARG_2), 1);\n"
                "\t\t\tif (ret < 0) {\n"
                "\t\t\t\tset_result_after_seccomp(tracee, ret);\n"
                "\t\t\t\tbreak;\n"
                "\t\t\t}\n"
                "\t\t\tif (path_first_byte == '\\0') {\n"
                "\t\t\t\tint dirfd = (int)peek_reg(tracee, ORIGINAL, SYSARG_1);\n"
                "\t\t\t\tchar proc_path[64];\n"
                "\t\t\t\tif (dirfd == AT_FDCWD)\n"
                "\t\t\t\t\tsnprintf(proc_path, sizeof(proc_path), \".\");\n"
                "\t\t\t\telse if (dirfd < 0) {\n"
                "\t\t\t\t\tset_result_after_seccomp(tracee, -EBADF);\n"
                "\t\t\t\t\tbreak;\n"
                "\t\t\t\t}\n"
                "\t\t\t\telse\n"
                "\t\t\t\t\tsnprintf(proc_path, sizeof(proc_path), \"/proc/self/fd/%d\", dirfd);\n"
                "\t\t\t\tword_t guest_path = alloc_mem(tracee, strlen(proc_path) + 1);\n"
                "\t\t\t\tif (guest_path == 0) {\n"
                "\t\t\t\t\tset_result_after_seccomp(tracee, -ENOMEM);\n"
                "\t\t\t\t\tbreak;\n"
                "\t\t\t\t}\n"
                "\t\t\t\tret = write_data(tracee, guest_path, proc_path, strlen(proc_path) + 1);\n"
                "\t\t\t\tif (ret < 0) {\n"
                "\t\t\t\t\tset_result_after_seccomp(tracee, ret);\n"
                "\t\t\t\t\tbreak;\n"
                "\t\t\t\t}\n"
                "\t\t\t\tset_sysnum(tracee, PR_fchmodat);\n"
                "\t\t\t\tpoke_reg(tracee, SYSARG_1, AT_FDCWD);\n"
                "\t\t\t\tpoke_reg(tracee, SYSARG_2, guest_path);\n"
                "\t\t\t\tpoke_reg(tracee, SYSARG_4, 0);\n"
                "\t\t\t\trestart_syscall_after_seccomp(tracee);\n"
                "\t\t\t\tbreak;\n"
                "\t\t\t}\n"
                "\t\t\t/* AT_EMPTY_PATH is ignored for non-empty pathnames. */\n"
                "\t\t} else if (flags != 0) {\n"
                "\t\t\tfprintf(stderr, \"PRoot: fchmodat2 flags=0x%lx not emulated; returning ENOSYS\\n\",\n"
                "\t\t\t\t(unsigned long)flags);\n"
                "\t\t\tset_result_after_seccomp(tracee, -ENOSYS);\n"
                "\t\t\tbreak;\n"
                "\t\t}\n"
                "\t\tset_sysnum(tracee, PR_fchmodat);\n"
                "\t\tpoke_reg(tracee, SYSARG_4, 0);\n"
                "\t\trestart_syscall_after_seccomp(tracee);\n"
                "\t\tbreak;\n"
                "\t}\n"
                "\n"
                "\tcase PR_set_robust_list:\n\t\tset_result_after_seccomp(tracee, -ENOSYS);",
            ),
        ],
    )

    # Capture the faulting address and ARM32 PC/SP when the guest dynamic
    # loader or executable stops with SIGSEGV. The ordinary exit message only
    # reports signal 11 and cannot distinguish a bad loader jump from a guest
    # ELF/TLS fault.
    patch_once(
        source / "tracee/event.c",
        [
            (
                "#include <sched.h>",
                "#include <sched.h>\n#include <signal.h>",
            ),
            (
                '#include "tracee/mem.h"',
                '#include "tracee/mem.h"\n#include "tracee/reg.h"',
            ),
            (
                "\t\tsignal = (tracee_status & 0xfff00) >> 8;\n",
                "\t\tsignal = (tracee_status & 0xfff00) >> 8;\n"
                "\n"
                "\t\tif (signal == SIGSEGV) {\n"
                "\t\t\tsiginfo_t info;\n"
                "\t\t\tint info_status = ptrace(PTRACE_GETSIGINFO, tracee->pid, NULL, &info);\n"
                "\t\t\tif (info_status == 0 && fetch_regs(tracee) == 0) {\n"
                "\t\t\t\tnote(tracee, WARNING, INTERNAL,\n"
                "\t\t\t\t\t\"vpid %\" PRIu64 \": SIGSEGV fault: si_code=%d si_addr=%p pc=%#lx sp=%#lx\",\n"
                "\t\t\t\t\ttracee->vpid, info.si_code, info.si_addr,\n"
                "\t\t\t\t\t(unsigned long) peek_reg(tracee, CURRENT, INSTR_POINTER),\n"
                "\t\t\t\t\t(unsigned long) peek_reg(tracee, CURRENT, STACK_POINTER));\n"
                "\t\t\t} else {\n"
                "\t\t\t\tnote(tracee, WARNING, INTERNAL,\n"
                "\t\t\t\t\t\"vpid %\" PRIu64 \": SIGSEGV fault details unavailable (siginfo=%d errno=%d)\",\n"
                "\t\t\t\t\ttracee->vpid, info_status, errno);\n"
                "\t\t\t}\n"
                "\t\t}\n",
            ),
        ],
    )

    # Log the final ELF load plan before the embedded ARM32 loader jumps
    # to the guest interpreter. This detects mappings that overwrite the
    # loader's fixed text page at LOADER_ADDRESS.
    patch_once(
        source / "execve/exit.c",
        [
            (
                '#include "execve/execve.h"',
                '''#include "execve/execve.h"
#include "arch.h"''',
            ),
            (
                "\telse\n\t\tentry_point = ELF_FIELD(tracee->load_info->elf_header, entry);\n",
                """\telse
\t\tentry_point = ELF_FIELD(tracee->load_info->elf_header, entry);

#if defined(ARCH_ARM_EABI)
    {
        size_t map_index;
        const size_t exec_count = talloc_array_length(tracee->load_info->mappings);
        note(tracee, INFO, INTERNAL,
             "ARM32 load plan: loader=%#lx final-entry=%#lx exec=%s type=%u entry=%#lx maps=%zu interpreter=%s",
             (unsigned long) LOADER_ADDRESS, (unsigned long) entry_point,
             tracee->load_info->user_path,
             (unsigned) ELF_FIELD(tracee->load_info->elf_header, type),
             (unsigned long) ELF_FIELD(tracee->load_info->elf_header, entry),
             exec_count,
             tracee->load_info->interp ? tracee->load_info->interp->user_path : "<none>");
        for (map_index = 0; map_index < exec_count; map_index++) {
            const Mapping *map = &tracee->load_info->mappings[map_index];
            note(tracee, INFO, INTERNAL,
                 "ARM32 exec map[%zu]: [%#lx, %#lx) prot=%#x flags=%#x",
                 map_index, (unsigned long) map->addr,
                 (unsigned long) (map->addr + map->length), map->prot, map->flags);
            if (map->addr < (word_t)(LOADER_ADDRESS + 0x4000) &&
                map->addr + map->length > (word_t)LOADER_ADDRESS)
                note(tracee, WARNING, INTERNAL,
                     "ARM32 exec map overlaps fixed loader text page at %#lx",
                     (unsigned long) LOADER_ADDRESS);
        }
        if (tracee->load_info->interp != NULL) {
            const size_t interp_count = talloc_array_length(tracee->load_info->interp->mappings);
            note(tracee, INFO, INTERNAL,
                 "ARM32 interpreter: %s type=%u entry=%#lx maps=%zu",
                 tracee->load_info->interp->user_path,
                 (unsigned) ELF_FIELD(tracee->load_info->interp->elf_header, type),
                 (unsigned long) ELF_FIELD(tracee->load_info->interp->elf_header, entry),
                 interp_count);
            for (map_index = 0; map_index < interp_count; map_index++) {
                const Mapping *map = &tracee->load_info->interp->mappings[map_index];
                note(tracee, INFO, INTERNAL,
                     "ARM32 interp map[%zu]: [%#lx, %#lx) prot=%#x flags=%#x",
                     map_index, (unsigned long) map->addr,
                     (unsigned long) (map->addr + map->length), map->prot, map->flags);
                if (map->addr < (word_t)(LOADER_ADDRESS + 0x4000) &&
                    map->addr + map->length > (word_t)LOADER_ADDRESS)
                    note(tracee, WARNING, INTERNAL,
                         "ARM32 interpreter map overlaps fixed loader text page at %#lx",
                         (unsigned long) LOADER_ADDRESS);
            }
        }
    }
#endif
""",
            ),
        ],
    )


    # Confirm that PROOT_LOADER reached PRoot and that the selected path is executable.
    patch_once(
        source / "execve/enter.c",
        [
            (
                "\tloader_path = get_loader_path(tracee);\n\tif (loader_path == NULL)\n",
                """    loader_path = get_loader_path(tracee);
    note(tracee, INFO, INTERNAL, "selected PRoot loader path: %s",
         loader_path != NULL ? loader_path : "<null>");
    if (loader_path != NULL && access(loader_path, X_OK) < 0) {
        note(tracee, WARNING, SYSTEM,
             "selected PRoot loader is not executable: %s (errno=%d)",
             loader_path, errno);
        return -errno;
    }
    if (loader_path == NULL)
""",
            ),
        ],
    )

    # At SIGSEGV, inspect the stopped tracee's real VMAs. This distinguishes
    # an unmapped loader entry from a mapped/non-executable one.
    patch_once(
        source / "tracee/event.c",
        [
            (
                "#include <signal.h>",
                '#include <signal.h>\n#include <stdio.h>',
            ),
            (
                "\t\t\t\t\t(unsigned long) peek_reg(tracee, CURRENT, STACK_POINTER));\n",
                """                    (unsigned long) peek_reg(tracee, CURRENT, STACK_POINTER));
                {
                    char maps_path[64];
                    char maps_line[256];
                    char exe_path[64];
                    char exe_target[256];
                    char previous_vma[256] = "<none>";
                    char next_vma[256] = "<none>";
                    unsigned long pc = (unsigned long) peek_reg(tracee, CURRENT, INSTR_POINTER);
                    unsigned long previous_end = 0;
                    unsigned long next_start = ~0UL;
                    bool pc_mapped = false;
                    bool have_previous = false;
                    bool have_next = false;
                    FILE *maps_file;
                    long page_size = sysconf(_SC_PAGE_SIZE);
                    ssize_t exe_length;
                    snprintf(exe_path, sizeof(exe_path), "/proc/%d/exe", tracee->pid);
                    exe_length = readlink(exe_path, exe_target, sizeof(exe_target) - 1);
                    if (exe_length >= 0) {
                        exe_target[exe_length] = '\0';
                        note(tracee, INFO, INTERNAL, "SIGSEGV tracee executable: %s", exe_target);
                    } else {
                        note(tracee, WARNING, INTERNAL,
                             "cannot read %s (errno=%d)", exe_path, errno);
                    }
                    note(tracee, INFO, INTERNAL,
                         "SIGSEGV address-space probe: pid=%d pc=%#lx page-size=%ld",
                         tracee->pid, pc, page_size);
                    snprintf(maps_path, sizeof(maps_path), "/proc/%d/maps", tracee->pid);
                    maps_file = fopen(maps_path, "r");
                    if (maps_file == NULL) {
                        note(tracee, WARNING, INTERNAL,
                             "cannot open %s (errno=%d)", maps_path, errno);
                    } else {
                        while (fgets(maps_line, sizeof(maps_line), maps_file) != NULL) {
                            unsigned long map_start = 0;
                            unsigned long map_end = 0;
                            if (sscanf(maps_line, "%lx-%lx", &map_start, &map_end) != 2)
                                continue;
                            if (pc >= map_start && pc < map_end) {
                                note(tracee, INFO, INTERNAL, "SIGSEGV PC mapping: %s", maps_line);
                                pc_mapped = true;
                            } else if (map_end <= pc && map_end >= previous_end) {
                                previous_end = map_end;
                                snprintf(previous_vma, sizeof(previous_vma), "%s", maps_line);
                                have_previous = true;
                            } else if (map_start > pc && map_start < next_start) {
                                next_start = map_start;
                                snprintf(next_vma, sizeof(next_vma), "%s", maps_line);
                                have_next = true;
                            }
                            if (map_start < 0x22000000UL && map_end > 0x1e000000UL)
                                note(tracee, INFO, INTERNAL, "SIGSEGV nearby VMA: %s", maps_line);
                        }
                        fclose(maps_file);
                        if (!pc_mapped) {
                            note(tracee, WARNING, INTERNAL,
                                 "SIGSEGV PC %#lx unmapped; previous VMA: %s",
                                 pc, have_previous ? previous_vma : "<none>");
                            note(tracee, WARNING, INTERNAL,
                                 "SIGSEGV PC %#lx unmapped; next VMA: %s",
                                 pc, have_next ? next_vma : "<none>");
                        }
                    }
                }
""",
            ),
        ],
    )

    print("ARM32 PRoot syscall compatibility patches applied and verified.")


if __name__ == "__main__":
    main()

