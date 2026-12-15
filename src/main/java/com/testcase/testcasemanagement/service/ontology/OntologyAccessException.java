package com.testcase.testcasemanagement.service.ontology;

/** 조회를 허용하지 않은 클래스·속성·관계를 쓰려 할 때 던진다. */
public class OntologyAccessException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public OntologyAccessException(String message) {
    super(message);
  }
}
