import xml.etree.ElementTree as ET
import re

def parse_rrn_txt(filepath):
    tables = []
    # Match pattern like: [1/162] DVSDTA.ASRDPF
    pattern = re.compile(r'\[\d+/\d+\]\s+([\w\d\.]+)\s*\|')
    with open(filepath, 'r') as f:
        for line in f:
            m = pattern.search(line)
            if m:
                table_path = m.group(1).strip()
                # Split schema and table name
                if '.' in table_path:
                    schema, name = table_path.split('.', 1)
                else:
                    schema, name = "UNKNOWN", table_path
                tables.append((schema.upper(), name.upper()))
    return tables

def parse_xml_metadata(filepath):
    tree = ET.parse(filepath)
    root = tree.getroot()
    
    # Map schemas
    schemas = {}
    for schema_el in root.findall('.//DBMMSchemas'):
        sid = schema_el.find('SchemaID').text.strip()
        name = schema_el.find('Name').text.strip()
        schemas[sid] = name.upper()

    # Map tables
    tables_map = {}
    for tbl_el in root.findall('.//DBMMTables'):
        tid = tbl_el.find('TableID').text.strip()
        name = tbl_el.find('Name').text.strip()
        sid = tbl_el.find('SchemaID').text.strip()
        cid = tbl_el.find('ConnectionID').text.strip()
        schemas_name = schemas.get(sid, "UNKNOWN")
        tables_map[tid] = {
            "name": name.upper(),
            "schema": schemas_name,
            "cid": cid
        }

    # Find the source connection ID (IsSource = Y)
    src_cid = "1"
    for conn_el in root.findall('.//DBMMConnections'):
        is_src = conn_el.find('IsSource')
        if is_src is not None and is_src.text.strip().upper() == 'Y':
            src_cid = conn_el.find('ConnectionID').text.strip()

    # Find replications for source connection
    reps = []
    for rep_el in root.findall('.//DBMMReplications'):
        src_tid = rep_el.find('SrcTableID').text.strip()
        if src_tid in tables_map:
            tbl_info = tables_map[src_tid]
            if tbl_info["cid"] == src_cid:
                reps.append((tbl_info["schema"], tbl_info["name"]))
    return reps, src_cid

def main():
    rrn_tables = parse_rrn_txt('RRN.txt')
    xml_reps, src_cid = parse_xml_metadata('Metadata_Deves_20260711.xml')
    
    print(f"Tables in RRN.txt: {len(rrn_tables)}")
    print(f"Source replications in Metadata_Deves_20260711.xml (Connection ID {src_cid}): {len(xml_reps)}")
    
    rrn_set = set(rrn_tables)
    xml_set = set(xml_reps)
    
    only_in_rrn = rrn_set - xml_set
    only_in_xml = xml_set - rrn_set
    
    if only_in_rrn:
        print(f"\nTables in RRN.txt but NOT in XML ({len(only_in_rrn)}):")
        for s, t in sorted(only_in_rrn):
            print(f"  - {s}.{t}")
            
    if only_in_xml:
        print(f"\nTables in XML but NOT in RRN.txt ({len(only_in_xml)}):")
        for s, t in sorted(only_in_xml):
            print(f"  - {s}.{t}")
            
    if not only_in_rrn and not only_in_xml:
        print("\nSUCCESS: The tables listed in RRN.txt match the replications defined in Metadata_Deves_20260711.xml exactly!")

if __name__ == '__main__':
    main()
