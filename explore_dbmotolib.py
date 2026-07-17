import os
import sys
import jpype
from pathlib import Path

# Set up classpaths for JT400 and qadmcli
jt400_path = "/home/ubuntu/_qoder/lib/lib/java8/jt400.jar"
if not jpype.isJVMStarted():
    jpype.startJVM(jpype.getDefaultJVMPath(), classpath=[jt400_path])

sys.path.append("/home/ubuntu/_qoder/qadmcli/src")
sys.path.append("/home/ubuntu/_qoder/qadmcli")

from qadmcli.config import load_config
from qadmcli.db.connection import AS400ConnectionManager

def explore():
    # Load connection configuration
    config_path = "/home/ubuntu/_qoder/qadmcli/config/connection.yaml"
    if not os.path.exists(config_path):
        config_path = "/home/ubuntu/_qoder/gs-vercount/config/connection.yaml"
        
    config = load_config(Path(config_path))
    
    # Apply overrides from env
    as400_user = os.getenv("AS400_USER")
    as400_pass = os.getenv("AS400_PASSWORD")
    if as400_user or as400_pass:
        config.as400 = config.as400.copy_with_overrides(
            user=as400_user or config.as400.user,
            password=as400_pass or config.as400.password,
        )
        
    os.environ["JT400_JAR"] = jt400_path

    print("Connecting to AS400...")
    with AS400ConnectionManager(config) as conn:
        print("Connected successfully!")
        
        # 1. Fetch all tables/physical files in the SYNITI library
        print("\n--- TABLES IN SYNITI ---")
        syniti_tables_query = """
            SELECT SYSTEM_TABLE_NAME, TABLE_TYPE, TABLE_TEXT 
            FROM QSYS2.SYSTABLES 
            WHERE SYSTEM_TABLE_SCHEMA = 'SYNITI'
            ORDER BY SYSTEM_TABLE_NAME
        """
        try:
            cursor = conn.execute(syniti_tables_query)
            tables = cursor.fetchall()
            for idx, t in enumerate(tables, 1):
                print(f"{idx}. Name: {t[0]}, Type: {t[1]}, Description: {t[2]}")
        except Exception as ex:
            print(f"Error querying SYNITI tables: {ex}")

        # 2. Fetch all objects in DBMOTOLIB using OBJECT_STATISTICS
        print("\n--- ALL OBJECTS IN DBMOTOLIB (using OBJECT_STATISTICS) ---")
        objects_query = """
            SELECT OBJNAME, OBJTYPE
            FROM TABLE(QSYS2.OBJECT_STATISTICS('DBMOTOLIB', '*ALL')) AS X
            ORDER BY OBJNAME
        """
        try:
            cursor = conn.execute(objects_query)
            objs = cursor.fetchall()
            for idx, obj in enumerate(objs, 1):
                print(f"{idx}. Name: {obj[0]}, Type: {obj[1]}")
        except Exception as ex:
            print(f"Error querying OBJECT_STATISTICS: {ex}")
        
        # 3. Fetch all tables in DBMOTOLIB
        print("\n--- TABLES IN DBMOTOLIB ---")
        tables_query = """
            SELECT SYSTEM_TABLE_NAME, TABLE_TYPE, TABLE_TEXT 
            FROM QSYS2.SYSTABLES 
            WHERE SYSTEM_TABLE_SCHEMA = 'DBMOTOLIB'
            ORDER BY SYSTEM_TABLE_NAME
        """
        cursor = conn.execute(tables_query)
        tables = cursor.fetchall()
        for idx, t in enumerate(tables, 1):
            print(f"{idx}. Name: {t[0]}, Type: {t[1]}, Description: {t[2]}")
            
        if not tables:
            print("No tables found in library DBMOTOLIB.")
            return

        # 3. For each table, get column definitions and print them
        for table in tables:
            table_name = table[0]
            # Convert system table name to python string if it's a java object
            table_name_str = str(table_name).strip()
            print(f"\n=========================================")
            print(f"TABLE: DBMOTOLIB.{table_name_str}")
            print(f"=========================================")
            
            columns_query = """
                SELECT COLUMN_NAME, DATA_TYPE, LENGTH, NUMERIC_SCALE, IS_NULLABLE
                FROM QSYS2.SYSCOLUMNS
                WHERE TABLE_SCHEMA = 'DBMOTOLIB' AND TABLE_NAME = ?
                ORDER BY ORDINAL_POSITION
            """
            cursor = conn.execute(columns_query, (table_name_str,))
            columns = cursor.fetchall()
            print("Columns:")
            for col in columns:
                print(f"  - {col[0]} ({col[1]} {col[2]},{col[3]}, Nullable: {col[4]})")
                
            # 4. Fetch first 5 rows of sample data
            try:
                data_query = f"SELECT * FROM DBMOTOLIB.{table_name_str} FETCH FIRST 5 ROWS ONLY"
                cursor = conn.execute(data_query)
                rows = cursor.fetchall()
                if rows:
                    print("\nSample Data (First 5 rows):")
                    col_names = [str(col[0]) for col in columns]
                    print(" | ".join(col_names))
                    print("-" * 50)
                    for r in rows:
                        # Convert each item in the row to python string to prevent join type errors
                        row_vals = [str(val) for val in r]
                        print(" | ".join(row_vals))
                else:
                    print("\nNo rows in table.")
            except Exception as ex:
                print(f"Error reading table content: {ex}")

if __name__ == "__main__":
    explore()
