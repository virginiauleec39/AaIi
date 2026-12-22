#!/usr/bin/env python3
"""Restore member names of class-less Cotopha script objects after load.

Older GLS3 execution images store no class records: script classes exist only
as dynamic ECSStructure objects whose member names are declared by their
default constructor (e.g. ``Bookmark::Bookmark`` executes ``obj.new.this``
for ``fSave`` / ``comment`` / ``time``).  Deserializing such an object used
to yield a structure with values but no member names, so any later member
access (the load/save list reading ``bookmark.fSave``) raised a script error.

The patch makes ``ECSContext::LoadObject`` run that declaration constructor
on a fresh class-less structure before ``ECSStructure::Load`` restores the
saved values, and makes ``ECSStructure::Load`` keep the declared names when
the stream carries an empty name table (and replace them when it does not).
"""

from pathlib import Path
import re

LOAD_OBJECT_MARKER = (
    "\t\t\t\tpObj = CreateObject( csvtObject, wstrType ) ;\n"
    "\t\t\t}\n"
    "\t\t\tbreak ;"
)

LOAD_OBJECT_INSERTION = """\t\t\t\tpObj = CreateObject( csvtObject, wstrType ) ;
\t\t\t\tif ( ( pObj != NULL ) && ( pObj->m_vtType == csvtObject ) )
\t\t\t\t{
\t\t\t\t\t// Old Cotopha images may carry no class record at all, in which
\t\t\t\t\t// case script classes exist only as dynamic structures and
\t\t\t\t\t// their member names are declared by the default constructor
\t\t\t\t\t// (e.g. "Bookmark::Bookmark" declares fSave/comment/time).
\t\t\t\t\t// Run that declaration before the saved members are restored,
\t\t\t\t\t// otherwise the restored values have no names to bind to.
\t\t\t\t\tECSStructure *\tpStruct = static_cast<ECSStructure*>( pObj ) ;
\t\t\t\t\tif ( ( pStruct->m_pClassInf == NULL ) && ( m_pcsxi != NULL )
\t\t\t\t\t\t&& ( !wstrType.IsEmpty() ) )
\t\t\t\t\t{
\t\t\t\t\t\tECSWideString\twstrCtorName = wstrType ;
\t\t\t\t\t\twstrCtorName += L"::" ;
\t\t\t\t\t\twstrCtorName += wstrType.CharPtr() ;
\t\t\t\t\t\tDWORD *\t\tpdwCtor = m_pcsxi->GetFunctionAddress( wstrCtorName.CharPtr() ) ;
\t\t\t\t\t\tif ( ( pdwCtor != NULL ) && ( *pdwCtor < m_pcsxi->m_dwImageSize ) )
\t\t\t\t\t\t{
\t\t\t\t\t\t\t// Only run the constructor when its prologue is a
\t\t\t\t\t\t\t// parameterless obj.enter with a single "this" reference
\t\t\t\t\t\t\t// argument, so no game logic executes during a restore.
\t\t\t\t\t\t\tconst BYTE *\tpCtor = m_pcsxi->m_pImage + *pdwCtor ;
\t\t\t\t\t\t\tDWORD\tdwRemain = m_pcsxi->m_dwImageSize - *pdwCtor ;
\t\t\t\t\t\t\tDWORD\tdwOffset = 5 ;
\t\t\t\t\t\t\tbool\tfParameterless = false ;
\t\t\t\t\t\t\tif ( ( dwRemain > 10 ) && ( pCtor[0] == 4 ) )
\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\tDWORD\tdwLength = *((const DWORD*) ( pCtor + 1 ) ) ;
\t\t\t\t\t\t\t\tbool\tfValid = true ;
\t\t\t\t\t\t\t\tif ( dwLength == 0x80000000 )
\t\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\t\tdwOffset += 4 ;
\t\t\t\t\t\t\t\t}
\t\t\t\t\t\t\t\telse if ( dwLength < 0x4000 )
\t\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\t\tdwOffset += dwLength * 2 ;
\t\t\t\t\t\t\t\t}
\t\t\t\t\t\t\t\telse
\t\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\t\tfValid = false ;
\t\t\t\t\t\t\t\t}
\t\t\t\t\t\t\t\tif ( fValid && ( dwOffset + 5 <= dwRemain ) )
\t\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\t\tDWORD\tdwArgCount = *((const DWORD*) ( pCtor + dwOffset ) ) ;
\t\t\t\t\t\t\t\t\tBYTE\tbytArgType = pCtor[dwOffset + 4] ;
\t\t\t\t\t\t\t\t\tfParameterless = ( dwArgCount == 1 )
\t\t\t\t\t\t\t\t\t\t&& ( bytArgType == csvtReference ) ;
\t\t\t\t\t\t\t\t}
\t\t\t\t\t\t\t}
\t\t\t\t\t\t\tif ( fParameterless )
\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\tECSContext *\tpDeclare = GetSystemContext() ;
\t\t\t\t\t\t\t\tif ( ( pDeclare != NULL ) && ( pDeclare != this ) )
\t\t\t\t\t\t\t\t{
\t\t\t\t\t\t\t\t\tECSReference *\tpRefThis = new_CSReference() ;
\t\t\t\t\t\t\t\t\tpRefThis->SetReference( pStruct, this ) ;
\t\t\t\t\t\t\t\t\tECSArray\targ ;
\t\t\t\t\t\t\t\t\targ.m_varArray.Add( pRefThis ) ;
\t\t\t\t\t\t\t\t\tDWORD\tdwSavedIp = pDeclare->m_ip ;
\t\t\t\t\t\t\t\t\tpDeclare->CallFunction( *pdwCtor, arg.m_varArray ) ;
\t\t\t\t\t\t\t\t\tpDeclare->m_ip = dwSavedIp ;
\t\t\t\t\t\t\t\t\targ.RemoveBetween( *this ) ;
\t\t\t\t\t\t\t\t}
\t\t\t\t\t\t\t}
\t\t\t\t\t\t}
\t\t\t\t\t}
\t\t\t\t}
\t\t\t}
\t\t\tbreak ;"""

STRUCTURE_LOAD = """ESLError ECSStructure::Load( ESLFileObject & file, ECSContext & context )
{
\tESLError\terr = ECSArray::Load( file, context ) ;
\tif ( err )
\t{
\t\treturn\terr ;
\t}
\tif ( m_staMember.GetSize( ) > 0 )
\t{
\t\t// These member names were declared beforehand by the class
\t\t// constructor (images without a class record). The saved stream
\t\t// normally carries an empty name table in that case; when it does
\t\t// carry names, they replace the declared ones rather than being
\t\t// appended a second time.
\t\tDWORD\tdwNameCount ;
\t\tif ( file.Read( &dwNameCount, sizeof(DWORD) ) < sizeof(DWORD) )
\t\t{
\t\t\treturn\teslErrGeneral ;
\t\t}
\t\tif ( dwNameCount == 0 )
\t\t{
\t\t\treturn\teslErrSuccess ;
\t\t}
\t\tfile.Seek( -((long int) sizeof(DWORD)), ESLFileObject::FromCurrent ) ;
\t\tm_staMember.RemoveAll( ) ;
\t}
\terr = m_staMember.LoadArray( file, context ) ;
\tif ( err )
\t{
\t\treturn\terr ;
\t}
\treturn\teslErrSuccess ;
}"""


def _replace(text, pattern, replacement, count=1):
    text, found = re.subn(pattern, lambda _: replacement, text, flags=re.S)
    if found != count:
        raise ValueError(f'legacy member declaration patch expected {count} matches, found {found}: {pattern}')
    return text


def patch_source(relative_path: str, text: str) -> str:
    name = Path(relative_path).name
    if name == 'glscs_context.cpp':
        if LOAD_OBJECT_MARKER not in text:
            raise ValueError('legacy member declaration patch: LoadObject marker not found')
        if 'pDeclare->CallFunction' in text:
            raise ValueError('legacy member declaration patch: LoadObject already patched')
        text = text.replace(LOAD_OBJECT_MARKER, LOAD_OBJECT_INSERTION, 1)
    elif name == 'glscsobj_structure.cpp':
        text = _replace(text,
            r'ESLError ECSStructure::Load\s*\( ESLFileObject & file, ECSContext & context \)\s*\{.*?\n\}',
            STRUCTURE_LOAD)
    return text