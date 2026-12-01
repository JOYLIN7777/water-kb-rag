-- 水利对象与监测数据库（本地测试库）
-- 依据水利部试行版表结构标准生成，字段标识保留原名

CREATE TABLE IF NOT EXISTS basin_base (
    "bas_code" CHAR(12),
    "bas_name" VARCHAR(100),
    "bas_low_left_long" NUMERIC(9,6),
    "bas_low_left_lat" NUMERIC(8,6),
    "bas_up_right_long" NUMERIC(9,6),
    "bas_up_right_lat" NUMERIC(8,6),
    "bas_cr_over_type" CHAR(1),
    "bas_ad_name" VARCHAR(100),
    "bas_grad" CHAR(1),
    "bas_area" NUMERIC(10,2),
    "mnun" VARCHAR(100),
    "bas_ov" VARCHAR(2000),
    "note" VARCHAR(256),
    "update_date" TIMESTAMP,
    "eff_date" TIMESTAMP
);
COMMENT ON TABLE basin_base IS 'basin_base';

CREATE TABLE IF NOT EXISTS river_base (
    "rv_code" CHAR(16),
    "rv_name" VARCHAR(100),
    "rv_sour_long" NUMERIC(9,6),
    "rv_sour_lat" NUMERIC(8,6),
    "rv_mou_long" NUMERIC(9,6),
    "rv_mou_lat" NUMERIC(8,6),
    "rv_sour_addr" VARCHAR(100),
    "rv_mou_addr" VARCHAR(100),
    "rv_grad" VARCHAR(2),
    "rv_type" CHAR(1),
    "rv_cr_over_type" CHAR(1),
    "rv_len" NUMERIC(8,2),
    "elev_sys" CHAR(1),
    "elev_sys_conver" NUMERIC(6,3),
    "hwps" NUMERIC(6,2),
    "esel" NUMERIC(6,2),
    "aver_slop" NUMERIC(6,3),
    "bank" CHAR(1),
    "rv_bas_area" NUMERIC(10,2),
    "flow_area" VARCHAR(2000),
    "if_inn_rv" CHAR(1),
    "adm_grad" CHAR(1),
    "rv_ov" VARCHAR(2000),
    "note" VARCHAR(256),
    "update_date" TIMESTAMP,
    "eff_date" TIMESTAMP
);
COMMENT ON TABLE river_base IS 'river_base';

CREATE TABLE IF NOT EXISTS reservoir_base (
    "res_code" CHAR(18),
    "res_name" VARCHAR(50),
    "res_cen_long" NUMERIC(9,6),
    "res_cen_lat" NUMERIC(8,6),
    "res_loc" VARCHAR(256),
    "res_type" CHAR(1),
    "rsfn" VARCHAR(50),
    "eng_grad" CHAR(1),
    "eng_scal" CHAR(1),
    "wat_shed_area" NUMERIC(9,2),
    "eng_stat" CHAR(1),
    "start_date" TIMESTAMP,
    "comp_date" TIMESTAMP,
    "mnun" VARCHAR(50),
    "cmun" VARCHAR(50),
    "adm_dep" CHAR(1),
    "res_ov" VARCHAR(2000),
    "note" VARCHAR(256),
    "update_date" TIMESTAMP,
    "eff_date" TIMESTAMP
);
COMMENT ON TABLE reservoir_base IS 'reservoir_base';

CREATE TABLE IF NOT EXISTS reservoir_feature (
    "res_code" CHAR(18),
    "elev_sys" CHAR(1),
    "elev_sys_conver" NUMERIC(6,3),
    "dead_lev" NUMERIC(8,2),
    "norm_wat_lev" NUMERIC(8,2),
    "upp_lev_flco" NUMERIC(8,2),
    "dsfllv" NUMERIC(8,2),
    "chfllv" NUMERIC(8,2),
    "drwlv" NUMERIC(8,2),
    "tot_cap" NUMERIC(9,2),
    "dead_cap" NUMERIC(9,2),
    "stor_fl_cap" NUMERIC(9,2),
    "flco_cap" NUMERIC(9,2),
    "norm_pool_stag_cap" NUMERIC(9,2),
    "dsflvlondy" NUMERIC(10,2),
    "dsflvlthdy" NUMERIC(10,2),
    "chflvl" NUMERIC(10,2),
    "dspkfl" NUMERIC(7,2),
    "chpkfl" NUMERIC(7,2),
    "avanrnam" NUMERIC(10,2),
    "avanpram" NUMERIC(5,1),
    "rsrrgtpfm" CHAR(1),
    "dsrcin" NUMERIC(5),
    "chrcin" NUMERIC(5),
    "ds_im_el" NUMERIC(8,2),
    "ch_im_el" NUMERIC(8,2),
    "note" VARCHAR(256),
    "update_date" TIMESTAMP,
    "eff_date" TIMESTAMP
);
COMMENT ON TABLE reservoir_feature IS 'reservoir_feature';

CREATE TABLE IF NOT EXISTS reservoir_water_monitor (
    "stcd" VARCHAR(18),
    "tm" TIMESTAMP,
    "rz" NUMERIC(7,3),
    "inq" NUMERIC(9,3),
    "w" NUMERIC(9,3),
    "blrz" NUMERIC(7,3),
    "otq" NUMERIC(9,3),
    "rwchrcd" CHAR(1),
    "rwptn" CHAR(1),
    "inqdr" NUMERIC(5,2),
    "msqmt" CHAR(1),
    "colmt" VARCHAR(2),
    "conn_time" TIMESTAMP,
    "create_time" TIMESTAMP,
    "gdwr_mdps" VARCHAR(30),
    "gdwr_mddt" TIMESTAMP,
    "coll_time" TIMESTAMP,
    "gdwr_dasc" VARCHAR(30),
    "reliability" CHAR(1),
    "command_id" VARCHAR(32)
);
COMMENT ON TABLE reservoir_water_monitor IS 'reservoir_water_monitor';

CREATE TABLE IF NOT EXISTS river_water_monitor (
    "stcd" VARCHAR(18),
    "tm" TIMESTAMP,
    "z" NUMERIC(7,3),
    "q" NUMERIC(9,3),
    "xsa" NUMERIC(9,3),
    "xsavv" NUMERIC(5,3),
    "xsmxv" NUMERIC(5,3),
    "flwchrcd" CHAR(1),
    "wptn" CHAR(1),
    "msqmt" CHAR(1),
    "msamt" CHAR(1),
    "msvmt" CHAR(1),
    "colmt" VARCHAR(2),
    "conn_time" TIMESTAMP,
    "create_time" TIMESTAMP,
    "gdwr_mdps" VARCHAR(30),
    "gdwr_mddt" TIMESTAMP,
    "coll_time" TIMESTAMP,
    "gdwr_dasc" VARCHAR(30),
    "reliability" CHAR(1),
    "command_id" VARCHAR(32)
);
COMMENT ON TABLE river_water_monitor IS 'river_water_monitor';

CREATE TABLE IF NOT EXISTS rainfall_monitor (
    "stcd" VARCHAR(18),
    "tm" TIMESTAMP,
    "intv" NUMERIC(5,2),
    "drp" NUMERIC(5,1),
    "pdr" NUMERIC(5,2),
    "dyp" NUMERIC(5,1),
    "wth" CHAR(1),
    "colmt" VARCHAR(2),
    "conn_time" TIMESTAMP,
    "create_time" TIMESTAMP,
    "gdwr_mdps" VARCHAR(30),
    "gdwr_mddt" TIMESTAMP,
    "coll_time" TIMESTAMP,
    "gdwr_dasc" VARCHAR(30),
    "reliability" CHAR(1),
    "command_id" VARCHAR(32)
);
COMMENT ON TABLE rainfall_monitor IS 'rainfall_monitor';
