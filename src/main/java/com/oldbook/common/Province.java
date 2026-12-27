package com.oldbook.common;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The 34 provinces and cities since 1 July 2025. Only names are kept, because a province can become a city
 * without changing its name.
 */
public enum Province {
	AN_GIANG("An Giang"),
	BAC_NINH("Bắc Ninh"),
	CA_MAU("Cà Mau"),
	CAN_THO("Cần Thơ"),
	CAO_BANG("Cao Bằng"),
	DA_NANG("Đà Nẵng"),
	DAK_LAK("Đắk Lắk"),
	DIEN_BIEN("Điện Biên"),
	DONG_NAI("Đồng Nai"),
	DONG_THAP("Đồng Tháp"),
	GIA_LAI("Gia Lai"),
	HA_NOI("Hà Nội"),
	HA_TINH("Hà Tĩnh"),
	HAI_PHONG("Hải Phòng"),
	HUE("Huế"),
	HUNG_YEN("Hưng Yên"),
	KHANH_HOA("Khánh Hòa"),
	LAI_CHAU("Lai Châu"),
	LAM_DONG("Lâm Đồng"),
	LANG_SON("Lạng Sơn"),
	LAO_CAI("Lào Cai"),
	NGHE_AN("Nghệ An"),
	NINH_BINH("Ninh Bình"),
	PHU_THO("Phú Thọ"),
	QUANG_NGAI("Quảng Ngãi"),
	QUANG_NINH("Quảng Ninh"),
	QUANG_TRI("Quảng Trị"),
	SON_LA("Sơn La"),
	TAY_NINH("Tây Ninh"),
	THAI_NGUYEN("Thái Nguyên"),
	THANH_HOA("Thanh Hóa"),
	HO_CHI_MINH("Thành phố Hồ Chí Minh"),
	TUYEN_QUANG("Tuyên Quang"),
	VINH_LONG("Vĩnh Long");

	private final String displayName;

	Province(String displayName) {
		this.displayName = displayName;
	}

	@JsonValue
	public String displayName() {
		return displayName;
	}
}
