#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Patch reims-graphics (iOS arm64e MH_BUNDLE) to fix the RgfxReplyReader /
RgfxSharedEvent self-deadlock in backboardd, and re-sign LC_CODE_SIGNATURE.
"""

from __future__ import annotations

import hashlib
import struct
import sys
import zipfile
from pathlib import Path

MH_MAGIC_64 = 0xFEEDFACF
LC_SEGMENT_64 = 0x19
LC_CODE_SIGNATURE = 0x1D

CSMAGIC_EMBEDDED_SIGNATURE = 0xFADE0CC0
CSMAGIC_REQUIREMENTS = 0xFADE0C01
CSMAGIC_CODEDIRECTORY = 0xFADE0C02
CSMAGIC_BLOBWRAPPER = 0xFADE0B01

CSSLOT_CODEDIRECTORY = 0x0
CSSLOT_REQUIREMENTS = 0x2
CSSLOT_SIGNATURESLOT = 0x10000

CS_ADHOC = 0x2
CS_EXECSEG_MAIN_BINARY = 0x1
MH_EXECUTE = 0x2
PAGE_SHIFT = 14
PAGE_SIZE = 1 << PAGE_SHIFT

BUNDLE_IDENT = "ai.aneesiqbal.reims-graphics"

ORIG_REGISTER_LSDA = bytes.fromhex(
    "ffff012b580cb802006408a802006c4cb80200b80110980200e00108b80200e8"
    "01440000ac0208b80200b40210000000"
)

PATCHED_REGISTER_LSDA = bytes.fromhex(
    "ffff01110090010000900110e40100a001a40100000000000000000000000000"
    "00000000000000000000000000000000"
)

LAYOUTS = [
    {
        "name": "iDroid-23102567",
        "off_register": 0x0FC778,
        "off_func_methods": 0x0FD9B8,
        "off_register_lsda": 0x138FEC,
        "orig_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400b0086544f9"
            "080140f9a8831df8020600b4f30300aae80400b008e58ab90800088b080140f9"
            "480500b5f40302aae80400b008f98ab96802088b020100f9e0430091e10313aa"
            "ef840094e00313aad78d0094f50300aae0230091e1430091c9840094f6630091"
            "ff1b00f9f00300f010820b9110420091f10316aab1b0edf2300ac1daf00f00f9"
            "c0220091e1230091e9840094d68201f8e0230091be840094e2630091e00314aa"
            "e10315aac77bff97e80400b008fd8ab96802088b000100f9e06300913e45fd97"
            "e0430091b2840094a8835df8290400b0296544f9290140f93f0108ebc1000054"
            "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd622830094f30300aae0630091"
            "2d45fd9702000014f30300aae04300919f84009402000014f30300aae00313aa"
            "ff810094"
        ),
        "patched_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400b0086544f9"
            "080140f9a8831df8620400b4f30300aae90400b028e58ab9086868f8c80300b5"
            "f40302aa28f98ab9626a28f8e00313aadd8d0094f50300aa0002805228830094"
            "f60300aadf0600f9e10313aaec840094e8630091f00300f010c20b91f10308aa"
            "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aad17bff97"
            "e80400b008fd8ab9606a28f8e06300914945fd97a8835df8290400b0296544f9"
            "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6"
            "2f830094f30300aae06300913a45fd97e00313aa128200947f2303d5f657bda9"
            "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5"
            "f30300aaa2840094e00313aae8820094fd7b42a9f44f41a9f657c3a8ff0f5fd6"
            "1f2003d5"
        ),
        "orig_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa0020009155800094e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "002000914a800094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d48a7e00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "8f7e0094f40300aaf00300d010820b9110420091f10300aab1b0edf2300ac1da"
            "108400f8612200912d800094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa"
            "f00300d010820b9110420091f10301aab1b0edf2300ac1da108500f801200091"
            "e00308aa1e8000140020009120800014000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa002000912f800094e00700f9800000b4620e40f9"
            "e00740f949890094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d449800014f30300aae00740f946800094e00313aa607d0094"
        ),
        "patched_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f9a8fbff97e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "000440f99dfbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d48a7e00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "8f7e0094f00300d010c20b91f10300aab1b0edf2300ac1da680640f9102000a9"
            "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6f00300d0"
            "10c20b91f10301aab1b0edf2300ac1da080440f9302000a90821009129008052"
            "090129f8c0035fd6000440f973fbff17000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa000440f92f800094e00700f9800000b4620e40f9"
            "e00740f949890094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d449800014f30300aae00740f946800094e00313aa607d0094"
        ),
        "orig_register_lsda": ORIG_REGISTER_LSDA,
        "patched_register_lsda": PATCHED_REGISTER_LSDA,
    },
    {
        "name": "iDroid-65902ebf",
        "off_register": 0x0FBD74,
        "off_func_methods": 0x0FCFB4,
        "off_register_lsda": 0x1380F0,
        "orig_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400d0080d44f9"
            "080140f9a8831df8020600b4f30300aae80400d008e58ab90800088b080140f9"
            "480500b5f40302aae80400d008f98ab96802088b020100f9e0430091e10313aa"
            "cf830094e00313aab78c0094f50300aae0230091e1430091a9830094f6630091"
            "ff1b00f91004009010820b9110420091f10316aab1b0edf2300ac1daf00f00f9"
            "c0220091e1230091c9830094d68201f8e02300919e830094e2630091e00314aa"
            "e10315aada7bff97e80400d008fd8ab96802088b000100f9e0630091ba47fd97"
            "e043009192830094a8835df8290400d0290d44f9290140f93f0108ebc1000054"
            "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd602820094f30300aae0630091"
            "a947fd9702000014f30300aae04300917f83009402000014f30300aae00313aa"
            "df800094"
        ),
        "patched_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400d0080d44f9"
            "080140f9a8831df8620400b4f30300aae90400d028e58ab9086868f8c80300b5"
            "f40302aa28f98ab9626a28f8e00313aabd8c0094f50300aa0002805208820094"
            "f60300aadf0600f9e10313aacc830094e86300911004009010c20b91f10308aa"
            "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aae47bff97"
            "e80400d008fd8ab9606a28f8e0630091c547fd97a8835df8290400d0290d44f9"
            "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6"
            "0f820094f30300aae0630091b647fd97e00313aaf28000947f2303d5f657bda9"
            "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5"
            "f30300aa82830094e00313aac8810094fd7b42a9f44f41a9f657c3a8ff0f5fd6"
            "1f2003d5"
        ),
        "orig_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa00200091357f0094e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "002000912a7f0094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d46a7d00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "6f7d0094f40300aaf00300d010820b9110420091f10300aab1b0edf2300ac1da"
            "108400f8612200910d7f0094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa"
            "f00300d010820b9110420091f10301aab1b0edf2300ac1da108500f801200091"
            "e00308aafe7e001400200091007f0014000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa002000910f7f0094e00700f9800000b4620e40f9"
            "e00740f929880094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d4297f0014f30300aae00740f9267f0094e00313aa407c0094"
        ),
        "patched_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f9a8fbff97e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "000440f99dfbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d46a7d00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "6f7d0094f00300d010c20b91f10300aab1b0edf2300ac1da680640f9102000a9"
            "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6f00300d0"
            "10c20b91f10301aab1b0edf2300ac1da080440f9302000a90821009129008052"
            "090129f8c0035fd6000440f973fbff17000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa000440f90f7f0094e00700f9800000b4620e40f9"
            "e00740f929880094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d4297f0014f30300aae00740f9267f0094e00313aa407c0094"
        ),
        "orig_register_lsda": ORIG_REGISTER_LSDA,
        "patched_register_lsda": PATCHED_REGISTER_LSDA,
    },
    {
        "name": "iDroid-cbbd0319",
        "off_register": 0x11528C,
        "off_func_methods": 0x116534,
        "off_register_lsda": 0x153B98,
        "orig_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191680400b0082540f9"
            "080140f9a8831df8020600b4f30300aa2805009008098fb90800088b080140f9"
            "480500b5f40302aa28050090081d8fb96802088b020100f9e0430091e10313aa"
            "24880094e00313aa88910094f50300aae0230091e1430091fe870094f6630091"
            "ff1b00f9300400d010c2289110420091f10316aab1b0edf2300ac1daf00f00f9"
            "c0220091e12300911e880094d68201f8e0230091f3870094e2630091e00314aa"
            "e10315aaab7aff972805009008218fb96802088b000100f9e0630091a615fd97"
            "e0430091e7870094a8835df8690400b0292540f9290140f93f0108ebc1000054"
            "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd65f860094f30300aae0630091"
            "9515fd9702000014f30300aae0430091d487009402000014f30300aae00313aa"
            "38850094"
        ),
        "patched_register": bytes.fromhex(
            "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191680400b0082540f9"
            "080140f9a8831df8620400b4f30300aa2905009028098fb9086868f8c80300b5"
            "f40302aa281d8fb9626a28f8e00313aa8e910094f50300aa0002805261860094"
            "f60300aadf0600f9e10313aa21880094e8630091300400d010022991f10308aa"
            "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aab57aff97"
            "2805009008218fb9606a28f8e0630091b115fd97a8835df8690400b0292540f9"
            "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6"
            "6c860094f30300aae0630091a215fd97e00313aa4b8500947f2303d5f657bda9"
            "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5"
            "f30300aad7870094e00313aa21860094fd7b42a9f44f41a9f657c3a8ff0f5fd6"
            "1f2003d5"
        ),
        "orig_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa0020009170830094e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "0020009165830094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d4a98100147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "ae810094f40300aa300400b010c2289110420091f10300aab1b0edf2300ac1da"
            "108400f86122009148830094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa"
            "300400b010c2289110420091f10301aab1b0edf2300ac1da108500f801200091"
            "e00308aa39830014002000913b830014000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa002000914a830094e00700f9800000b4620e40f9"
            "e00740f9f58c0094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d464830014f30300aae00740f961830094e00313aa7f800094"
        ),
        "patched_func_methods": bytes.fromhex(
            "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f98efbff97e00313aa"
            "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa"
            "000440f983fbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6"
            "208e38d4a98100147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052"
            "ae810094300400b010022991f10300aab1b0edf2300ac1da680640f9102000a9"
            "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6300400b0"
            "10022991f10301aab1b0edf2300ac1da080440f9302000a90821009129008052"
            "090129f8c0035fd6000440f959fbff17000100b4100040f9f10300aab1b0edf2"
            "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9"
            "fd7b02a9fd830091f30301aa000440f94a830094e00700f9800000b4620e40f9"
            "e00740f9f58c0094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca"
            "5000f0b6208e38d464830014f30300aae00740f961830094e00313aa7f800094"
        ),
        "orig_register_lsda": ORIG_REGISTER_LSDA,
        "patched_register_lsda": PATCHED_REGISTER_LSDA,
    },
]


def _build_adhoc_superblob(
    code_bytes: bytes,
    ident: str,
    exec_seg_limit: int,
    exec_seg_flags: int,
) -> bytes:
    req_blob = struct.pack(">III", CSMAGIC_REQUIREMENTS, 12, 0)
    cms_blob = struct.pack(">II", CSMAGIC_BLOBWRAPPER, 8)

    n_special = 2
    code_limit = len(code_bytes)
    n_code = (code_limit + PAGE_SIZE - 1) // PAGE_SIZE

    ident_bytes = ident.encode("utf-8") + b"\x00"
    cd_header_size = 88
    ident_offset = cd_header_size
    hash_offset = ident_offset + len(ident_bytes) + n_special * 32
    cd_total_size = hash_offset + n_code * 32

    cd_header = struct.pack(
        ">9I4B4I4Q",
        CSMAGIC_CODEDIRECTORY,
        cd_total_size,
        0x00020400,
        CS_ADHOC,
        hash_offset,
        ident_offset,
        n_special,
        n_code,
        code_limit,
        32,
        2,
        0,
        PAGE_SHIFT,
        0,
        0,
        0,
        0,
        0,
        0,
        exec_seg_limit,
        exec_seg_flags,
    )

    special_bytes = hashlib.sha256(req_blob).digest() + (b"\x00" * 32)
    code_hashes = bytearray()
    for off in range(0, code_limit, PAGE_SIZE):
        code_hashes.extend(hashlib.sha256(code_bytes[off : off + PAGE_SIZE]).digest())

    cd_blob = cd_header + ident_bytes + special_bytes + bytes(code_hashes)
    blobs = [
        (CSSLOT_CODEDIRECTORY, cd_blob),
        (CSSLOT_REQUIREMENTS, req_blob),
        (CSSLOT_SIGNATURESLOT, cms_blob),
    ]
    index_size = 12 + len(blobs) * 8
    total_size = index_size + sum(len(b) for _, b in blobs)

    out = bytearray(struct.pack(">III", CSMAGIC_EMBEDDED_SIGNATURE, total_size, len(blobs)))
    cur_off = index_size
    for btype, bdata in blobs:
        out.extend(struct.pack(">II", btype, cur_off))
        cur_off += len(bdata)
    for _, bdata in blobs:
        out.extend(bdata)
    return bytes(out)


def sign_macho_adhoc_bytes(raw_in: bytes | bytearray, ident: str = BUNDLE_IDENT) -> bytes:
    raw = bytearray(raw_in)
    magic, _, _, filetype, ncmds, sizeofcmds, _, _ = struct.unpack_from("<8I", raw, 0)
    if magic != MH_MAGIC_64:
        raise ValueError(f"Expected thin 64-bit Mach-O ({hex(MH_MAGIC_64)}), got {hex(magic)}")
    exec_seg_flags = CS_EXECSEG_MAIN_BINARY if filetype == MH_EXECUTE else 0

    off = 32
    linkedit_cmd_off = None
    linkedit_fileoff = 0
    codesig_cmd_off = None
    codesig_dataoff = None
    text_filesize = 0

    for _ in range(ncmds):
        cmd, cmdsize = struct.unpack_from("<II", raw, off)
        if cmd == LC_SEGMENT_64:
            segname = raw[off + 8 : off + 24].split(b"\x00", 1)[0].decode("utf-8", "replace")
            _, _, fileoff, filesize = struct.unpack_from("<QQQQ", raw, off + 24)
            if segname == "__TEXT":
                text_filesize = filesize
            elif segname == "__LINKEDIT":
                linkedit_cmd_off = off
                linkedit_fileoff = fileoff
        elif cmd == LC_CODE_SIGNATURE:
            codesig_cmd_off = off
            codesig_dataoff = struct.unpack_from("<I", raw, off + 8)[0]
        off += cmdsize
        if off > 32 + sizeofcmds:
            break

    if linkedit_cmd_off is None or codesig_cmd_off is None or codesig_dataoff is None:
        raise ValueError("Mach-O missing __LINKEDIT or LC_CODE_SIGNATURE")

    probe = _build_adhoc_superblob(bytes(raw[:codesig_dataoff]), ident, text_filesize, exec_seg_flags)
    padded_sig_size = (len(probe) + 15) & ~15
    new_linkedit_filesize = (codesig_dataoff - linkedit_fileoff) + padded_sig_size
    new_linkedit_vmsize = (new_linkedit_filesize + PAGE_SIZE - 1) & ~(PAGE_SIZE - 1)

    struct.pack_into("<I", raw, codesig_cmd_off + 12, padded_sig_size)
    struct.pack_into("<Q", raw, linkedit_cmd_off + 32, new_linkedit_vmsize)
    struct.pack_into("<Q", raw, linkedit_cmd_off + 48, new_linkedit_filesize)

    superblob = _build_adhoc_superblob(bytes(raw[:codesig_dataoff]), ident, text_filesize, exec_seg_flags)
    padded = superblob + b"\x00" * (padded_sig_size - len(superblob))
    return bytes(raw[:codesig_dataoff]) + padded


def patch_reims_graphics_bytes(data: bytes) -> tuple[bytes, str]:
    for layout in LAYOUTS:
        o_reg, o_fn, o_lsda = layout["off_register"], layout["off_func_methods"], layout["off_register_lsda"]
        if (
            data[o_reg : o_reg + len(layout["patched_register"])] == layout["patched_register"]
            and data[o_fn : o_fn + len(layout["patched_func_methods"])] == layout["patched_func_methods"]
            and data[o_lsda : o_lsda + len(layout["patched_register_lsda"])] == layout["patched_register_lsda"]
        ):
            return sign_macho_adhoc_bytes(data, BUNDLE_IDENT), f"already_patched ({layout['name']})"

    for layout in LAYOUTS:
        o_reg, o_fn, o_lsda = layout["off_register"], layout["off_func_methods"], layout["off_register_lsda"]
        if (
            data[o_reg : o_reg + len(layout["orig_register"])] == layout["orig_register"]
            and data[o_fn : o_fn + len(layout["orig_func_methods"])] == layout["orig_func_methods"]
            and data[o_lsda : o_lsda + len(layout["orig_register_lsda"])] == layout["orig_register_lsda"]
        ):
            buf = bytearray(data)
            buf[o_reg : o_reg + len(layout["patched_register"])] = layout["patched_register"]
            buf[o_fn : o_fn + len(layout["patched_func_methods"])] = layout["patched_func_methods"]
            buf[o_lsda : o_lsda + len(layout["patched_register_lsda"])] = layout["patched_register_lsda"]
            return sign_macho_adhoc_bytes(buf, BUNDLE_IDENT), f"patched ({layout['name']})"

    names = ", ".join(l["name"] for l in LAYOUTS)
    raise ValueError(
        f"reims-graphics binary layout does not match any known pattern ({names}); "
        "upstream binary may have changed; check RgfxSharedEvent patch status."
    )


def main() -> int:
    if len(sys.argv) < 2:
        print(
            f"Usage:\n"
            f"  {sys.argv[0]} <path/to/reims-graphics>\n"
            f"  {sys.argv[0]} --from-apk <upstream.apk> <out-bundle-dir>",
            file=sys.stderr,
        )
        return 2

    if sys.argv[1] == "--from-apk":
        if len(sys.argv) != 4:
            print(f"Usage: {sys.argv[0]} --from-apk <upstream.apk> <out-bundle-dir>", file=sys.stderr)
            return 2
        apk_path = Path(sys.argv[2])
        out_dir = Path(sys.argv[3])
        out_dir.mkdir(parents=True, exist_ok=True)
        prefix = "assets/gpu/reims-graphics.bundle/"
        with zipfile.ZipFile(apk_path, "r") as zf:
            for info in zf.infolist():
                if info.is_dir() or not info.filename.startswith(prefix):
                    continue
                rel = info.filename[len(prefix) :]
                if not rel:
                    continue
                dst = out_dir / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                raw = zf.read(info.filename)
                if rel == "reims-graphics":
                    patched, status = patch_reims_graphics_bytes(raw)
                    dst.write_bytes(patched)
                    print(f"{status}: {dst} ({len(patched)} bytes)")
                else:
                    dst.write_bytes(raw)
        return 0

    target = Path(sys.argv[1])
    patched, status = patch_reims_graphics_bytes(target.read_bytes())
    target.write_bytes(patched)
    print(f"{status}: {target} ({len(patched)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
