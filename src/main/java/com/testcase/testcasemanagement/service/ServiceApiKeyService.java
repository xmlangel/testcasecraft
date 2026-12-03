package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.ServiceApiKey;
import com.testcase.testcasemanagement.repository.ServiceApiKeyRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * ICT-521: 서비스 API 키 조회·저장. ServiceApiKeyController 가 리포지토리를 직접 쓰던 호출을 받는다.
 *
 * <p>컨트롤러에 트랜잭션이 없었으므로 이 서비스에도 붙이지 않는다. 각 호출은 리포지토리 기본 트랜잭션으로 따로 커밋된다.
 */
@Service
public class ServiceApiKeyService {

  private final ServiceApiKeyRepository serviceApiKeyRepository;

  public ServiceApiKeyService(ServiceApiKeyRepository serviceApiKeyRepository) {
    this.serviceApiKeyRepository = serviceApiKeyRepository;
  }

  public List<ServiceApiKey> findAll() {
    return serviceApiKeyRepository.findAll();
  }

  public Optional<ServiceApiKey> findById(String id) {
    return serviceApiKeyRepository.findById(id);
  }

  /** 발급자가 만든 키를 최신순으로 돌려준다. 비활성 키도 포함한다. */
  public List<ServiceApiKey> findByCreatedByOrderByCreatedAtDesc(String createdBy) {
    return serviceApiKeyRepository.findByCreatedByOrderByCreatedAtDesc(createdBy);
  }

  public Optional<ServiceApiKey> findByIdAndCreatedBy(String id, String createdBy) {
    return serviceApiKeyRepository.findByIdAndCreatedBy(id, createdBy);
  }

  /** 해시값으로 활성 키를 찾는다. 원본 키는 저장하지 않으므로 호출하는 쪽이 해시를 넘긴다. */
  public Optional<ServiceApiKey> findByApiKeyAndIsActiveTrue(String apiKeyHash) {
    return serviceApiKeyRepository.findByApiKeyAndIsActiveTrue(apiKeyHash);
  }

  public ServiceApiKey save(ServiceApiKey key) {
    return serviceApiKeyRepository.save(key);
  }
}
