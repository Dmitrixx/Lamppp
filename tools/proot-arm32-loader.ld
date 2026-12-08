/* Position-independent ARM32 PRoot trampoline for Android 9.
 *
 * The projector kernel relocates the packaged ET_EXEC loader's PT_LOAD to
 * 0x26400000 but leaves its entry PC at the fixed e_entry 0x20000000.
 * Build a static ET_DYN image instead: the sole PT_LOAD starts at virtual
 * address zero and _start is at offset 0x4000. The kernel then applies its
 * load bias to both the segment and e_entry, so execution starts at
 * load_bias + 0x4000 inside the mapped segment.
 */
ENTRY(_start)

PHDRS
{
  loader PT_LOAD FILEHDR PHDRS FLAGS(5);
  stack PT_GNU_STACK FLAGS(6);
}

SECTIONS
{
  . = 0x4000;

  .text :
  {
    *(.text .text.* .gnu.linkonce.t.*)
  } :loader

  .rodata :
  {
    *(.rodata .rodata.* .gnu.linkonce.r.*)
  } :loader

  .ARM.extab :
  {
    *(.ARM.extab* .gnu.linkonce.armextab.*)
  } :loader

  .ARM.exidx :
  {
    *(.ARM.exidx* .gnu.linkonce.armexidx.*)
  } :loader

  .data :
  {
    *(.data .data.* .gnu.linkonce.d.*)
    *(.got .got.*)
    *(.init_array .init_array.*)
    *(.fini_array .fini_array.*)
    *(.preinit_array .preinit_array.*)
  } :loader

  .bss :
  {
    *(.bss .bss.*)
    *(COMMON)
  } :loader

  /DISCARD/ :
  {
    *(.comment*)
    *(.note*)
    *(.eh_frame*)
  }
}
