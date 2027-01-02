package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MyInsuranceOverviewVO {
    private List<InsurancePolicyVO> policies;
    private List<InsuranceClaimVO> claims;
}
