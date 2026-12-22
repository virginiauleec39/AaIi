#!/usr/bin/env python3
"""Preserve member names when dynamic Cotopha structures are copied/moved.

Class-less GLS3 structures keep their member names in ECSStrBufTagArray.
The legacy array assignment overload did not restore the base pointer table,
so ECSStructure::Duplicate() produced structures with values but zero member
names (breaking saved BustupInfo/Bookmark objects).  Also make moving into a
fresh structure adopt the source layout instead of silently leaving empty
cells, and let class-less destinations acquire members on named assignment.
"""

from pathlib import Path
import re


STRBUF_ASSIGN_PATTERN = (
    r'\t+const ECSStrTagArray & operator = \( const ECSStrBufTagArray & array \)\n'
    r'\t+\{\n.*?\n\t\t\}'
)

STRBUF_ASSIGN_REPLACEMENT = """\t\tconst ECSStrBufTagArray & operator = ( const ECSStrBufTagArray & array )
\t\t{
\t\t\tif ( this != &array )
\t\t\t{
\t\t\t\tRemoveAll( ) ;
\t\t\t\tconst unsigned int\tnCount = (unsigned int) array.GetSize( ) ;
\t\t\t\tfor ( unsigned int i = 0 ; i < nCount ; i ++ )
\t\t\t\t{
\t\t\t\t\tconst wchar_t *\tpwszStr = array.GetAt( i ) ;
\t\t\t\t\tAdd( pwszStr ? pwszStr : L"" ) ;
\t\t\t\t}
\t\t\t\tm_idxSorted = array.m_idxSorted ;
\t\t\t}
\t\t\treturn\t*this ;
\t\t}"""

DUPLICATE_ASSIGN_PATTERN = (
    r'\tif \( m_pClassInf == NULL \)\n'
    r'\t\{\n'
    r'\t\tpObj->m_staMember = m_staMember ;\n'
    r'\t\}'
)

DUPLICATE_ASSIGN_REPLACEMENT = """\tif ( m_pClassInf == NULL )
\t{
\t\t// ECSStrBufTagArray::operator= must rebuild the base pointer table;
\t\t// copy the names explicitly so duplicates keep their member layout.
\t\tpObj->m_staMember.RemoveAll( ) ;
\t\tconst unsigned int\tnMember = (unsigned int) m_staMember.GetSize( ) ;
\t\tfor ( unsigned int i = 0 ; i < nMember ; i ++ )
\t\t{
\t\t\tconst wchar_t *\tpwszName = m_staMember.GetAt( i ) ;
\t\t\tpObj->m_staMember.Add( pwszName ? pwszName : L"" ) ;
\t\t}
\t}"""

MOVE_FROM_STRUCTURE = """ESLError ECSStructure::MoveFromStructure
\t\t\t( ECSContext & context, const ECSStructure & obj )
{
\tESLError\terr ;
\tif ( &obj == this )
\t{
\t\treturn\teslErrSuccess ;
\t}
\t// Old Cotopha images may leave a dynamically declared structure without
\t// any member table (function argument or default array cell).  Adopt the
\t// source layout in that case; the old index-based copy found only NULL
\t// destination slots and silently left an empty object behind.
\tif ( ( m_pClassInf == NULL ) && ( m_staMember.GetSize( ) == 0 )
\t\t&& ( m_varArray.GetSize( ) == 0 ) )
\t{
\t\tconst int\tnCount = (int) obj.m_varArray.GetSize( ) ;
\t\tfor ( int i = 0 ; i < nCount ; i ++ )
\t\t{
\t\t\tconst wchar_t *\tpwszName = obj.GetVariableName( i ) ;
\t\t\tif ( pwszName == NULL )
\t\t\t{
\t\t\t\tcontinue ;
\t\t\t}
\t\t\tECSObject *\tpSrc = obj.m_varArray.GetAt( i ) ;
\t\t\tECSObject *\tpValue = NULL ;
\t\t\tif ( pSrc != NULL )
\t\t\t{
\t\t\t\tif ( pSrc->m_vtType == csvtReference )
\t\t\t\t{
\t\t\t\t\tpValue = new ECSReference( ((ECSReference*) pSrc)->m_pRef ) ;
\t\t\t\t}
\t\t\t\telse
\t\t\t\t{
\t\t\t\t\tpValue = pSrc->Duplicate( ) ;
\t\t\t\t}
\t\t\t}
\t\t\terr = AddNewVariable( pwszName, pValue ) ;
\t\t\tif ( err )
\t\t\t{
\t\t\t\treturn\terr ;
\t\t\t}
\t\t}
\t\treturn\teslErrSuccess ;
\t}
\tif ( ( obj.m_pClassInf == m_pClassInf ) && ( m_pClassInf != NULL ) )
\t{
\t\tfor ( int i = 0 ; i < (int) obj.m_varArray.GetSize( ) ; i ++ )
\t\t{
\t\t\terr = MoveMemberAt( context, i, obj.m_varArray.GetAt(i) ) ;
\t\t\tif ( err )
\t\t\t{
\t\t\t\treturn\terr ;
\t\t\t}
\t\t}
\t}
\telse
\t{
\t\tfor ( int i = 0 ; i < (int) obj.m_varArray.GetSize( ) ; i ++ )
\t\t{
\t\t\tconst wchar_t *\tpwszName = obj.GetVariableName( i ) ;
\t\t\tif ( pwszName != NULL )
\t\t\t{
\t\t\t\terr = MoveMemberAs
\t\t\t\t\t( context, pwszName, obj.m_varArray.GetAt(i) ) ;
\t\t\t\tif ( err )
\t\t\t\t{
\t\t\t\t\treturn\terr ;
\t\t\t\t}
\t\t\t}
\t\t}
\t}
\treturn\teslErrSuccess ;
}"""

MOVE_MEMBER_AS = """ESLError ECSStructure::MoveMemberAs
\t( ECSContext & context, const wchar_t * pwszName, ECSObject * obj )
{
\tint\tiMember = FindVariableIndex( pwszName ) ;
\tif ( iMember >= 0 )
\t{
\t\treturn\tMoveMemberAt( context, iMember, obj ) ;
\t}
\tif ( ( m_pClassInf == NULL ) && ( obj != NULL ) )
\t{
\t\t// Dynamically declared legacy structures can acquire members on
\t\t// assignment when the destination is a fresh typed parameter or a
\t\t// default array cell whose member table has not been declared yet.
\t\tECSObject *\tpValue ;
\t\tif ( obj->m_vtType == csvtReference )
\t\t{
\t\t\tpValue = new ECSReference( ((ECSReference*) obj)->m_pRef ) ;
\t\t}
\t\telse
\t\t{
\t\t\tpValue = obj->Duplicate( ) ;
\t\t}
\t\treturn\tAddNewVariable( pwszName, pValue ) ;
\t}
\treturn\teslErrSuccess ;
}"""


def _sub_once(text, pattern, replacement, label):
    text, count = re.subn(pattern, lambda _: replacement, text, count=1, flags=re.S)
    if count != 1:
        raise ValueError(f'dynamic structure patch: {label} expected 1 match, found {count}')
    return text


def patch_source(relative_path: str, text: str) -> str:
    name = Path(relative_path).name
    if name == 'glsscriptobj.h':
        text = _sub_once(text, STRBUF_ASSIGN_PATTERN, STRBUF_ASSIGN_REPLACEMENT,
                         'ECSStrBufTagArray operator=')
    elif name == 'glscsobj_structure.cpp':
        text = _sub_once(text, DUPLICATE_ASSIGN_PATTERN, DUPLICATE_ASSIGN_REPLACEMENT,
                         'ECSStructure::Duplicate member copy')
        text = _sub_once(text,
                         r'ESLError ECSStructure::MoveFromStructure\s*\( ECSContext & context, const ECSStructure & obj \)\s*\{.*?\n\}',
                         MOVE_FROM_STRUCTURE, 'ECSStructure::MoveFromStructure')
        text = _sub_once(text,
                         r'ESLError ECSStructure::MoveMemberAs\s*\( ECSContext & context, const wchar_t \* pwszName, ECSObject \* obj \)\s*\{.*?\n\}',
                         MOVE_MEMBER_AS, 'ECSStructure::MoveMemberAs')
    return text
