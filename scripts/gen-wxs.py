#!/usr/bin/env python3
"""把 Windows 免安装目录打包成 MSI（wixl，可在 Linux 上构建）"""
import os
import sys
import uuid

SRC = "/workspace/.vendor/pkg/LocalLM-win"
OUT = sys.argv[1] if len(sys.argv) > 1 else "/workspace/locallm/dist/LocalLM-0.10.0-win64.msi"
VERSION = "0.10.0"
UPGRADE = "{7E1A2B34-9C5D-4F60-8A11-2D3C4B5A6E77}"
NS = uuid.UUID("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
LAUNCHER = "LocalLM.bat"

counter = [0]
cids = []


def gid(key: str) -> str:
    return "{" + str(uuid.uuid5(NS, "locallm:" + key)).upper() + "}"


def esc(s: str) -> str:
    return (s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace('"', "&quot;"))


def walk(path: str, rel_prefix: str) -> str:
    """返回该目录内的 <Directory>/<Component> 片段"""
    xml = []
    for name in sorted(os.listdir(path)):
        full = os.path.join(path, name)
        rel = os.path.join(rel_prefix, name) if rel_prefix else name
        if os.path.isdir(full):
            did = "d%d" % counter[0]
            counter[0] += 1
            xml.append(f'<Directory Id="{did}" Name="{esc(name)}">{walk(full, rel)}</Directory>')
        else:
            counter[0] += 1
            cid = "c%d" % counter[0]
            fid = "f%d" % counter[0]
            cids.append(cid)
            xml.append(
                f'<Component Id="{cid}" Guid="{gid(rel)}" Win64="yes">'
                f'<File Id="{fid}" Source="{esc(full)}" KeyPath="yes"/>'
                f'</Component>'
            )
    return "".join(xml)


tree = walk(SRC, "")

shortcut = f'''
<Component Id="cShortcut" Guid="{gid("shortcut")}" Win64="yes">
  <Shortcut Id="scDesktop" Name="LocalLM" Description="本地大模型"
            Target="[INSTALLDIR]{LAUNCHER}" WorkingDirectory="INSTALLDIR"/>
  <Shortcut Id="scMenu" Name="LocalLM" Description="本地大模型"
            Target="[INSTALLDIR]{LAUNCHER}" WorkingDirectory="INSTALLDIR"/>
  <RegistryValue Root="HKCU" Key="Software\\LocalLM" Name="installed"
                 Type="integer" Value="1" KeyPath="yes"/>
</Component>'''

xml = f'''<?xml version="1.0" encoding="utf-8"?>
<Wix xmlns="http://schemas.microsoft.com/wix/2006/wi">
  <Product Id="*" Name="LocalLM" Language="1033" Version="{VERSION}"
           Manufacturer="LocalLM" UpgradeCode="{UPGRADE}">
    <Package InstallerVersion="500" Compressed="yes" InstallScope="perMachine" Platform="x64"/>
    <MajorUpgrade DowngradeErrorMessage="已安装更高版本，请先卸载。" />
    <Media Id="1" Cabinet="LocalLM.cab" EmbedCab="yes" />
    <Directory Id="TARGETDIR" Name="SourceDir">
      <Directory Id="ProgramFiles64Folder">
        <Directory Id="INSTALLDIR" Name="LocalLM">
          {tree}
          {shortcut}
        </Directory>
      </Directory>
    </Directory>
    <Feature Id="Main" Title="LocalLM" Level="1">
      {"".join(f'<ComponentRef Id="{c}" />' for c in cids)}
      <ComponentRef Id="cShortcut" />
    </Feature>
  </Product>
</Wix>
'''

wxs = "/workspace/locallm/dist/locallm.wxs"
os.makedirs(os.path.dirname(wxs), exist_ok=True)
with open(wxs, "w") as f:
    f.write(xml)
print("wxs:", wxs, "组件数:", len(cids))
