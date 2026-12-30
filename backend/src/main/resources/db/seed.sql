INSERT INTO accounts (id, holder_name, balance) VALUES
 (1,'Victim',200000), (2,'C',0),
 (3,'M1',0), (4,'M2',5000), (5,'M3',3000), (6,'M4',0), (7,'M5',0),
 (8,'Asha',60000), (9,'Ravi',45000), (10,'Meena',80000), (11,'Imran',30000),
 (12,'Priya',55000), (13,'John',40000), (14,'Kavita',70000), (15,'Arjun',35000),
 (16,'Sara',50000), (17,'Vikram',65000), (18,'Neha',25000), (19,'Dev',90000)
ON DUPLICATE KEY UPDATE balance = VALUES(balance), held_amount = 0, status = 'ACTIVE';
